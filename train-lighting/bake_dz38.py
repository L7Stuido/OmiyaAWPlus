"""Bake DZ38 vehicle-local probe irradiance and an opacity grid for added lamps."""
import argparse
import base64
import gzip
import io
import json
from pathlib import Path

import numpy as np
from PIL import Image

# Minecraft blocks relative to the placed block centre, north-facing block import.
LOW = np.array([-5., -2., -10.])
SIZE = np.array([20, 14, 40])
MASK_RATE = 8
SOURCES = {'顶棚阅读灯': (5., (0,-1,0)), '尾灯镜片': (3., (0,0,1)),
           '回钩日行灯': (4., (0,0,-1)), '独立灯芯': (4., (0,0,-1))}


def bake(model):
    d = json.loads(model.read_bytes())
    if any(any(g.get('rotation', [])) for g in d['groups'] + d['elements']):
        raise ValueError('This rig requires rest-pose rotations to be applied first')
    textures = [np.array(Image.open(io.BytesIO(base64.b64decode(t['source'].split(',')[1]))).convert('RGBA')) for t in d['textures']]
    grid = np.zeros(tuple((SIZE * MASK_RATE // 2)[::-1]), dtype='u1')
    fixed = np.zeros_like(grid)
    moving = set()
    animated = {uid for clip in d['animations'] for uid,track in clip['animators'].items() if track.get('keyframes')}
    def visit(node, inherited=False):
        if isinstance(node,str):
            if inherited: moving.add(node)
            return
        for child in node['children']:
            visit(child,inherited or node['uuid'] in animated)
    for node in d['outliner']: visit(node)
    lamps = []
    for e in d['elements']:
        vertices = {k: (np.asarray(v) + e['origin']) / 16 - [0,.5,0] for k,v in e['vertices'].items()}
        light = SOURCES.get(e['name'])
        samples = []
        for face in e['faces'].values():
            keys = face['vertices']
            idx = face['texture']
            tex = textures[idx]
            uv = np.array([face['uv'][k] for k in keys])
            xyz = np.array([vertices[k] for k in keys])
            if light:
                u,v = np.floor(uv.mean(axis=0)).astype(int)
                samples.append((textures[idx+1][v,u,1], tex[v,u,:3]))
                continue
            for j in range(1,len(keys)-1):
                corners = [0,j,j+1]
                a,b,c = xyz[corners]
                # Sample thin triangles densely enough to cover sub-voxel sheet metal.
                steps = max(1,int(np.ceil(max(np.linalg.norm(b-a),np.linalg.norm(c-a),np.linalg.norm(c-b))*MASK_RATE*1.8)))
                s,t = np.triu_indices(steps+1)
                w = np.stack([1-t/steps,(t-s)/steps,s/steps],axis=1)
                coords = np.floor((w @ xyz[corners] - LOW)*MASK_RATE).astype(int)
                px = np.floor(w @ uv[corners]).astype(int)
                alpha = tex[px[:,1].clip(0,tex.shape[0]-1),px[:,0].clip(0,tex.shape[1]-1),3]
                # Store one attenuation per contiguous window crossing.
                opacity = np.where(alpha > 245,255,alpha*.55).astype('u1')
                np.maximum.at(grid,tuple(coords.T[::-1]),opacity)
                if e['uuid'] not in moving:
                    np.maximum.at(fixed,tuple(coords.T[::-1]),opacity)
        if light and samples:
            emission,rgb = max(samples,key=lambda s:int(s[0]))
            if emission:
                direction = np.array(light[1])
                centre = np.mean(list(vertices.values()),axis=0) + direction*.12
                lamps.append((centre, direction, light[0], (rgb/255.)**2.2, emission/255.))
    points = np.indices(tuple(SIZE[::-1])).reshape(3,-1)[::-1].T*.5 + LOW + .25
    field = np.zeros((6,len(points),3))
    for centre,direction,radius,rgb,power in lamps:
        delta = points-centre
        dist = np.linalg.norm(delta,axis=1)
        valid = np.where(dist < radius)[0]
        v = delta[valid]
        ray_steps = int(np.ceil(radius*MASK_RATE*1.5))
        transmission = np.ones(len(v))
        previous = np.zeros(len(v),dtype='u1')
        for f in np.linspace(0,1,ray_steps)[1:-1]:
            xyz = np.floor((centre+f*v-LOW)*MASK_RATE).astype(int)
            opacity = grid[tuple(xyz.T[::-1])]
            # Stop just before the receiver so solid surfaces can receive light.
            enters = (opacity>previous) & ((1-f)*dist[valid]>.19)
            transmission[enters] *= (255-opacity[enters].astype(float))/(255-previous[enters].astype(float))
            previous = opacity
        angular = np.maximum(0,(v @ direction)/np.maximum(.001,dist[valid]))
        weight = transmission*(1-dist[valid]/radius)**2/(1+.4*dist[valid]**2)*(.15+.85*angular)*power
        incoming = -v/np.maximum(.001,dist[valid,None])
        for axis in range(3):
            for side,sign in enumerate([1,-1]):
                cosine = np.maximum(0, sign*incoming[:,axis])
                field[axis*2+side,valid] += (weight*cosine)[:,None]*rgb
    print(f'{len(lamps)} emitting meshes, {len(points)} probes, {np.count_nonzero(field.max(axis=(0,2)))} lit')
    return np.round(np.clip(field,0,1)*255).astype('u1').tobytes()+grid.tobytes(), fixed.tobytes()


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('model',type=Path)
    parser.add_argument('output',type=Path)
    args = parser.parse_args()
    args.output.parent.mkdir(parents=True,exist_ok=True)
    field, hull = bake(args.model)
    args.output.write_bytes(gzip.compress(field,mtime=0))
    (args.output.parent/'dz38-fixed-hull.gz').write_bytes(gzip.compress(hull,mtime=0))

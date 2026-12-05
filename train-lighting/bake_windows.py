"""Build side-window apertures in vehicle coordinates from the same model as the probe field."""
import json
from pathlib import Path
import numpy as np
import gzip
import base64, io
from PIL import Image


def generate(model):
    d = json.loads(model.read_bytes())
    tex = [np.array(Image.open(io.BytesIO(base64.b64decode(t['source'].split(',')[1]))).convert('RGBA')) for t in d['textures']]
    lamps, panes = [], []
    for e in d['elements']:
        xyz = (np.asarray(list(e['vertices'].values())) + e['origin'])/16 - [0,.5,0]
        fs = list(e['faces'].values())
        if e['name'] == '顶棚阅读灯':
            colors = []
            for f in fs:
                u,v = np.floor(np.asarray(list(f['uv'].values())).mean(axis=0)).astype(int)
                i=f['texture']
                colors.append((int(tex[i+1][v,u,1]),tex[i][v,u,:3]))
            power,c=max(colors,key=lambda x:x[0])
            lamps.append((xyz.mean(axis=0)-[0,.12,0],(c/255.)**2.2*power/255))
        elif e['name'] in ('推拉窗','外推式安全窗') and any('glazing' in d['textures'][f['texture']]['name'] for f in fs):
            lo,hi=xyz.min(axis=0),xyz.max(axis=0)
            f=next(f for f in fs if 'glazing' in d['textures'][f['texture']]['name'])
            u,v=np.mean(list(f['uv'].values()),axis=0).astype(int)
            panes.append(((lo+hi)[0]/2,lo[1:],hi[1:],1-tex[f['texture']][v,u,3]/255))
    if not lamps or not panes: raise ValueError('Missing DZ38 lights or side panes')
    # A platform may be at another elevation. Bake horizontal receivers at 1/4 block
    # in height and 1/8 along the windows so adjacent mullions stay distinct.
    hull=np.frombuffer(gzip.decompress((Path(__file__).parent/'src/main/resources/dz38-fixed-hull.gz').read_bytes()),dtype='u1').reshape(160,56,80)
    iz,iy,ix=np.indices((144,18,128))
    p=np.stack([(ix+.5)/8-8,(iy+.5)/4-3,(iz+.5)/8-9],axis=-1)
    field=np.zeros(p.shape,dtype='f4')
    for x,lo,hi,tau in panes:
        mid=(lo+hi)/2
        for lamp,rgb in sorted(lamps,key=lambda item:np.linalg.norm(item[0]-[x,*mid]))[:2]:
            ray=p-lamp
            f=(x-lamp[0])/np.where(abs(ray[...,0])>.001,ray[...,0],.001)
            at=lamp[1:]+ray[...,1:]*f[...,None]
            margin=np.minimum(at-lo,hi-at).min(axis=-1)
            valid=(margin>0)&(p[...,0]*np.sign(x)>abs(x)+.12)&(f>0)&(f<1)
            v=ray[valid]
            dist=np.linalg.norm(v,axis=-1)
            frac=f[valid]
            visible=np.ones(len(v),dtype=bool)
            for a in np.linspace(.06,.94,20):
                sample=lamp+v*(a*frac[:,None])
                grid=np.floor((sample+[5,2,10])*8).astype(int)
                visible &= hull[grid[:,2],grid[:,1],grid[:,0]]<248
            cosine=np.maximum(0,-v[:,1]/dist)
            field[valid]+=((2.0*tau*visible*cosine**2)/(1+.32*dist**2))[:,None]*rgb
    print(len(panes),'panes,',len(lamps),'ceiling lamps,',np.count_nonzero(field[...,0]),'illuminated samples')
    return np.round(np.clip(field,0,1)*255).astype('u1').tobytes()


if __name__ == '__main__':
    import sys
    Path(sys.argv[2]).write_bytes(gzip.compress(generate(Path(sys.argv[1])),mtime=0))

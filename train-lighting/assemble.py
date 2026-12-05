"""Assemble a NeoForge distribution, retaining all three mod IDs and their mixin configs."""
import argparse
import json
import os
import tomllib
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED


def assemble(workshop, doors, lighting, target):
    path = 'META-INF/jarjar/metadata.json'
    target.parent.mkdir(exist_ok=True,parents=True)
    tmp=target.with_suffix('.tmp')
    with ZipFile(workshop) as base, ZipFile(tmp,'w') as out:
        metadata=json.loads(base.read(path)) if path in base.namelist() else {'jars':[]}
        for ent in base.infolist():
            if ent.filename != path:
                out.writestr(ent,base.read(ent))
        for jar, artifact in [(doors, 'omiyadoors'), (lighting, 'omiya-train-lighting')]:
            with ZipFile(jar) as nested:
                info = tomllib.loads(nested.read('META-INF/neoforge.mods.toml').decode('utf-8'))
                version = info['mods'][0]['version']
            dest='META-INF/jarjar/'+jar.name
            out.write(jar,dest,compress_type=ZIP_DEFLATED)
            metadata['jars'].append({'identifier':{'group':'jp.omiyalab','artifact':artifact},'version':{'range':'['+version+',)','artifactVersion':version},'path':dest,'isObfuscated':False})
        out.writestr(path,json.dumps(metadata,indent=2))
    os.replace(tmp,target)


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    for arg in ('workshop','doors','lighting','target'): parser.add_argument(arg,type=Path)
    assemble(**vars(parser.parse_args()))

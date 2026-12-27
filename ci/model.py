"""A single triangle with a Z-facing normal, encoded as glTF and GLB."""
import base64
import json
import struct

vertices = struct.pack("<9f", -1,-1,0, 1,-1,0, 0,1,0)
doc = dict(asset=dict(version="2.0"), scene=0, scenes=[dict(nodes=[0])],
           nodes=[dict(mesh=0)], meshes=[dict(primitives=[dict(attributes=dict(POSITION=0))])],
           accessors=[dict(bufferView=0, componentType=5126, count=3, type="VEC3",
                           min=[-1,-1,0], max=[1,1,0])],
           bufferViews=[dict(buffer=0, byteLength=len(vertices))], buffers=[dict(byteLength=len(vertices))])
payload = json.dumps(doc).encode()
payload += b' ' * (-len(payload) % 4)
glb = (struct.pack('<4sIIII', b'glTF', 2, 28+len(payload)+len(vertices), len(payload), 0x4e4f534a)
       + payload + struct.pack('<I4s', len(vertices), b'BIN\0') + vertices)
doc['buffers'][0]['uri'] = 'data:application/octet-stream;base64,' + base64.b64encode(vertices).decode()
gltf = json.dumps(doc).encode()

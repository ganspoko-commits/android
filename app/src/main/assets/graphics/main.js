import * as T from './lib/three/three.js';

document.body.style.margin = '0';
const canvas = document.createElement('canvas');
canvas.style.display = 'block';
document.body.appendChild(canvas);
const gl = canvas.getContext('webgl2', {antialias:true});
if (!gl) {
  document.body.textContent = 'WebGL 2 недоступен на этом устройстве';
  throw Error(document.body.textContent);
}
const renderer = new T.WebGLRenderer({canvas, context:gl, antialias:true});
const scene = new T.Scene();
scene.background = new T.Color(0x101824);
const camera = new T.PerspectiveCamera(50,1,0.1,100);
camera.position.z = 4;
const controls = new T.OrbitControls(camera,canvas);
const mesh = new T.Mesh(new T.BoxGeometry(),new T.MeshNormalMaterial());
scene.add(mesh);

function resize() {
  renderer.setSize(innerWidth,innerHeight);
  camera.aspect = innerWidth/innerHeight;
  camera.updateProjectionMatrix();
}
addEventListener('resize',resize);
resize();
renderer.setAnimationLoop(time => {
  mesh.rotation.y = time*.0004;
  controls.update();
  renderer.render(scene,camera);
});
console.log('THREE_' + 'READY', T.REVISION);

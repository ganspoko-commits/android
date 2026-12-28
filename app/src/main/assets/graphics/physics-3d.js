import RAPIER from './lib/rapier3d/0.19.3/rapier.mjs';
import * as T from './lib/three/three.js';

async function main() {
  await RAPIER.init();
  const world = new RAPIER.World({x:0,y:-9.81,z:0});
  const ground = world.createRigidBody(RAPIER.RigidBodyDesc.fixed().setTranslation(0,-0.2,0));
  world.createCollider(RAPIER.ColliderDesc.cuboid(4,.2,4),ground);
  const box = world.createRigidBody(RAPIER.RigidBodyDesc.dynamic().setTranslation(0,3.8,0));
  world.createCollider(RAPIER.ColliderDesc.cuboid(.5,.5,.5).setRestitution(.45),box);

  document.body.style.cssText='margin:0;overflow:hidden';
  const renderer = new T.WebGLRenderer({antialias:true});
  document.body.appendChild(renderer.domElement);
  const scene = new T.Scene();
  scene.background = new T.Color(0x101b2c);
  const camera = new T.PerspectiveCamera(42,1,.1,100);
  const controls = new T.OrbitControls(camera,renderer.domElement);
  controls.target.set(0,1.5,0);
  camera.position.set(6,6,9);
  controls.update();
  function resize() {
    camera.aspect=innerWidth/innerHeight;
    camera.updateProjectionMatrix();
    renderer.setPixelRatio(devicePixelRatio);
    renderer.setSize(innerWidth,innerHeight);
  }
  resize();
  addEventListener('resize',resize);
  scene.add(new T.HemisphereLight(0xfff9ef,0x8097be,1.7));
  const sun=new T.DirectionalLight(0xffffff,3);
  sun.position.set(4,8,2);
  scene.add(sun);
  function mesh(w,h,d,color) {
    const m=new T.Mesh(new T.BoxGeometry(w,h,d),new T.MeshStandardMaterial({color}));
    scene.add(m);
    return m;
  }
  mesh(8,.4,8,0x314766).position.y=-.2;
  const grid=new T.GridHelper(8,16,0x8fead7,0x56728c);
  grid.position.y=.003;
  scene.add(grid);
  const cube=mesh(1,1,1,0x63efd0);
  const reset=document.body.appendChild(document.createElement('button'));
  reset.style.cssText='position:fixed;left:16px;bottom:16px;padding:12px 20px;background:#8fead7;color:#102030;border:0;border-radius:12px';
  reset.textContent='Сбросить';
  reset.onclick=()=>{
    box.setTranslation({x:0,y:3.8,z:0},true);
    box.setLinvel({x:0,y:0,z:0},true);
    box.setRotation({x:0,y:0,z:0,w:1},true);
    box.setAngvel({x:1,y:.3,z:.55},true);
  };
  reset.click();
  function draw() {
    cube.position.copy(box.translation());
    cube.quaternion.copy(box.rotation());
    renderer.render(scene,camera);
  }

  // Keep the physics step independent of display refresh rate.
  world.timestep=1/60;
  let previous=performance.now(), elapsed=0;
  function frame(now) {
    elapsed+=Math.min(.1,(now-previous)/1000);
    previous=now;
    while (elapsed>=world.timestep) {
      world.step();
      elapsed-=world.timestep;
    }
    draw();
    requestAnimationFrame(frame);
  }
  requestAnimationFrame(frame);
}
main().catch(error=>{ document.body.textContent=String(error); console.error(error); });

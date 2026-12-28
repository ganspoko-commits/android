import RAPIER from './lib/rapier2d/0.19.3/rapier.mjs';

async function main() {
  await RAPIER.init();
  const world = new RAPIER.World({x:0, y:-9.81});
  const ground = world.createRigidBody(RAPIER.RigidBodyDesc.fixed().setTranslation(0,-0.2));
  world.createCollider(RAPIER.ColliderDesc.cuboid(4,0.2), ground);
  const ball = world.createRigidBody(RAPIER.RigidBodyDesc.dynamic().setTranslation(0,4));
  world.createCollider(RAPIER.ColliderDesc.ball(0.42).setRestitution(0.76), ball);

  document.body.style.cssText = 'margin:0;background:#101b2c;overflow:hidden';
  const canvas = document.body.appendChild(document.createElement('canvas'));
  canvas.style.cssText = 'display:block;width:100vw;height:100vh;touch-action:none';
  const ctx = canvas.getContext('2d');
  function resize() {
    canvas.width = innerWidth * devicePixelRatio;
    canvas.height = innerHeight * devicePixelRatio;
  }
  resize();
  addEventListener('resize',resize);
  function scale() { return Math.min(canvas.width/9,canvas.height/6); }
  canvas.onpointerdown = e => {
    const x = (e.clientX/innerWidth - 0.5)*canvas.width/scale();
    ball.setTranslation({x:Math.max(-3.5,Math.min(3.5,x)),y:4},true);
    ball.setLinvel({x:0,y:0},true);
  };
  function draw() {
    const w=canvas.width, h=canvas.height, s=scale();
    ctx.setTransform(1,0,0,1,0,0);
    ctx.clearRect(0,0,w,h);
    ctx.translate(w/2,h/2+2*s);
    ctx.scale(s,-s);
    ctx.fillStyle='#455a78';
    ctx.fillRect(-4,-0.4,8,0.4);
    ctx.fillStyle='#8fead7';
    ctx.fillRect(-4,-0.04,8,0.04);
    const {x,y}=ball.translation();
    const light=ctx.createRadialGradient(x-.15,y+.18,0,x,y,.43);
    light.addColorStop(0,'#ffecbb');
    light.addColorStop(1,'#f77a42');
    ctx.fillStyle=light;
    ctx.beginPath();
    ctx.arc(x,y,.42,0,Math.PI*2);
    ctx.fill();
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

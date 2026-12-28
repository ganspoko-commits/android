import R2 from './lib/rapier2d/0.19.3/rapier.mjs';
import R3 from './lib/rapier3d/0.19.3/rapier.mjs';

async function collision(R, dimensions) {
  await R.init();
  const gravity = dimensions === 2 ? {x:0,y:-9.81} : {x:0,y:-9.81,z:0};
  const world = new R.World(gravity);
  const ground = world.createRigidBody(R.RigidBodyDesc.fixed());
  const floor = dimensions === 2 ? R.ColliderDesc.cuboid(5,.25) : R.ColliderDesc.cuboid(5,.25,5);
  world.createCollider(floor,ground);
  const position = dimensions === 2 ? [0,3] : [0,3,0];
  const body = world.createRigidBody(R.RigidBodyDesc.dynamic().setTranslation(...position));
  world.createCollider(R.ColliderDesc.ball(.5),body);
  for (let i=0;i<120;i++) world.step();
  const y = body.translation().y;
  world.free();
  if (!(Math.abs(y-.75)<.02)) throw Error('Unexpected resting height ' + y);
}
Promise.all([collision(R2,2),collision(R3,3)])
  .then(()=>console.log('RAPIER_' + 'CONTACT_OK'))
  .catch(e=>console.error(e));

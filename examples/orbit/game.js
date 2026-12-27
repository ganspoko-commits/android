// Координаты сцены в логических пикселях. Объекты можно двигать в редакторе.
const canvas = document.querySelector('canvas');
const ctx = canvas.getContext('2d');
ctx.scale(2, 2);
const stars = Array.from({length: 130}, () => [Math.random()*360, Math.random()*540, Math.random()*1.5]);
const images = new Map();
let scene, ship, target, items, state, lastTime, angle, score;
const keys = new Set();

function reset() {
  ship = {...scene.objects.find(o => o.type === 'player')};
  items = scene.objects.filter(o => o.type !== 'player');
  target = {...ship};
  state = 'ready';
  score = 0;
  angle = 0;
  lastTime = performance.now();
}

function aim(e) {
  const box = canvas.getBoundingClientRect();
  target.x = Math.min(344, Math.max(16, 360*(e.clientX-box.left)/box.width));
  target.y = Math.min(490, Math.max(56, 540*(e.clientY-box.top)/box.height));
}

function update(dt) {
  if (state !== 'play') return;
  const x = Number(keys.has('ArrowRight')) - Number(keys.has('ArrowLeft'));
  const y = Number(keys.has('ArrowDown')) - Number(keys.has('ArrowUp'));
  if (keys.size) {
    target.x = Math.min(344, Math.max(16, ship.x + x*30));
    target.y = Math.min(490, Math.max(56, ship.y + y*30));
  }
  const dx = target.x-ship.x, dy = target.y-ship.y;
  const distance = Math.hypot(dx, dy);
  if (distance > 0) {
    const k = Math.min(1, dt*scene.speed/distance);
    ship.x += k*dx;
    ship.y += k*dy;
    angle = Math.atan2(dy,dx) + Math.PI/2;
  }
  for (const item of items) {
    const d = Math.hypot(ship.x-item.x,ship.y-item.y);
    if (item.type === 'rock' && d < 28) { state = 'lost'; return; }
    if (item.type === 'crystal' && d < 23) {
      items = items.filter(o => o !== item);
      score++;
    }
  }
  if (!items.some(o => o.type === 'crystal')) state = 'won';
}

function polygon(points, color) {
  ctx.fillStyle = color;
  ctx.beginPath();
  points.forEach(([x,y]) => ctx.lineTo(x,y));
  ctx.closePath();
  ctx.fill();
}

function drawItem(o,t) {
  ctx.save();
  ctx.translate(o.x,o.y);
  if (o.type === 'player') ctx.rotate(angle);
  const image = images.get(o.sprite);
  if (image && image.naturalWidth) {
    const radius = {player:16,rock:20,crystal:12}[o.type];
    ctx.drawImage(image,-radius,-radius,2*radius,2*radius);
  } else if (o.type === 'player') {
    polygon([[-5,9],[0,20+Math.sin(t*0.02)*3],[5,9]],'#ffba6b');
    polygon([[0,-16],[14,13],[0,8],[-14,13]],'#f0fbff');
    polygon([[0,-10],[6,7],[0,4],[-6,7]],'#3986ab');
  } else if (o.type === 'rock') {
    polygon([[-18,-9],[-6,-20],[10,-17],[20,-3],[13,15],[-5,20],[-20,7]],'#7b506c');
    polygon([[-18,-9],[-6,-20],[10,-17],[17,-6],[2,5],[-13,4]],'#d38b87');
    polygon([[-9,-9],[-2,-14],[4,-9],[0,-3]],'#985f75');
  } else {
    ctx.shadowColor='#36ffc8'; ctx.shadowBlur=15+6*Math.sin(t*0.005);
    polygon([[0,-13],[10,0],[0,13],[-10,0]],'#59ebc2');
    polygon([[0,-13],[0,4],[-10,0]],'#e4fff7');
  }
  ctx.restore();
}

function label(text,x,y,size,color,align='center') {
  ctx.textAlign=align;
  ctx.fillStyle=color;
  ctx.font='bold '+size+'px sans-serif';
  ctx.fillText(text,x,y);
}

function frame(t) {
  update(Math.min(0.04, (t-lastTime)/1000));
  const status = {ready:'Коснитесь поля', play:'Полёт', lost:'Столкновение', won:'Победа'}[state] + ' · ' + score;
  if (canvas.getAttribute('aria-label') !== status) canvas.setAttribute('aria-label', status);
  lastTime=t;
  const bg=ctx.createRadialGradient(284,155,8,180,224,360);
  bg.addColorStop(0,'#24365c'); bg.addColorStop(1,'#090e25');
  ctx.fillStyle=bg;
  ctx.fillRect(0,0,360,540);
  ctx.fillStyle='#809ac5';
  for (const [x,y,r] of stars) ctx.fillRect(x,(y+t*0.004*r)%540,r,r);
  ctx.strokeStyle='#304464';
  for (const r of [140,190,250]) {
    ctx.beginPath(); ctx.arc(300,144,r,0,Math.PI*2); ctx.stroke();
  }
  items.forEach(item => drawItem(item,t));
  drawItem(ship,t);
  label('ОРБИТА',18,30,15,'#e5f1ff','left');
  label('◆  '+score+' / '+scene.objects.filter(o=>o.type==='crystal').length,342,30,16,'#7af5d4','right');
  if (state==='lost' || state==='won') {
    ctx.fillStyle='#080e21d9'; ctx.fillRect(0,0,360,540);
    label(state==='won'?'Все кристаллы собраны!':'Столкновение',180,250,22,'#fff');
    label('Коснитесь для рестарта',180,286,15,'#7af5d4');
  } else label(state==='ready'?'Ведите корабль к кристаллам':'Обходите астероиды',180,522,14,'#adc7e9');
  requestAnimationFrame(frame);
}

async function start() {
  scene = await (await fetch('scene.json')).json();
  if (scene.format !== 'base-2d-v1' || !scene.objects.some(o=>o.type==='player')) throw Error('Проверьте scene.json');
  for (const o of scene.objects) {
    if (o.sprite && !images.has(o.sprite)) {
      const img = new Image();
      img.src = o.sprite.split('/').map(encodeURIComponent).join('/');
      img.onerror = () => console.warn('Спрайт не загружен: '+o.sprite);
      images.set(o.sprite,img);
    }
  }
  reset();
  canvas.onpointerdown = e => {
    if (state==='lost' || state==='won') { reset(); return; }
    canvas.setPointerCapture(e.pointerId);
    state='play';
    aim(e);
  };
  canvas.onpointermove = e => { if (canvas.hasPointerCapture(e.pointerId)) aim(e); };
  document.onkeydown = e => {
    if (e.key==='Enter') reset();
    if (e.key.startsWith('Arrow')) { keys.add(e.key); if(state==='ready') state='play'; }
  };
  document.onkeyup = e => { keys.delete(e.key); if (!keys.size) target={...ship}; };
  console.log('Сцена загружена · '+scene.objects.length);
  requestAnimationFrame(frame);
}
start().catch(e=>{console.error(e.message);label('Ошибка сцены · проверьте журнал',180,270,15,'#ffb998');});

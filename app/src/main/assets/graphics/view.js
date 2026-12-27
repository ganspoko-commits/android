const canvas = document.querySelector('canvas');
const info = document.querySelector('#info');
const stats = document.querySelector('#stats');
const reset = document.querySelector('#reset');
const path = decodeURIComponent(location.hash.slice(1));
const gl = canvas.getContext('webgl2', {antialias:true});
const unavailable = 'WebGL 2 недоступен. Проверьте Android System WebView и поддержку GPU.';
function error(message) {
  info.textContent = message;
  console.error(message);
}
canvas.addEventListener('webglcontextlost', e => {
  e.preventDefault();
  error('Графический контекст потерян. Нажмите «Заново».');
});

async function start() {
  if (gl) {
    const debug = gl.getExtension('WEBGL_debug_renderer_info');
    info.textContent = [
      gl.getParameter(gl.VERSION),
      gl.getParameter(debug ? debug.UNMASKED_RENDERER_WEBGL : gl.RENDERER),
      'Текстуры до ' + gl.getParameter(gl.MAX_TEXTURE_SIZE) + ' px',
      'Выборки MSAA до ' + gl.getParameter(gl.MAX_SAMPLES)
    ].join('\n');
  } else error(unavailable);
  console.log('GPU_CHECK ' + info.textContent);
  if (!gl && !path) return;
  const T = await import('./lib/three/three.js');
  const scene = new T.Scene();
  scene.background = new T.Color(0x101824);
  const camera = new T.PerspectiveCamera(45, 1, 0.01, 100);
  let subject, mixer;
  if (path) {
    document.querySelector('#title').textContent = path;
    info.textContent = 'Загрузка модели…';
    const url = '/' + path.split('/').map(encodeURIComponent).join('/');
    const manager = new T.LoadingManager();
    const missing = [];
    manager.onError = uri => missing.push(uri);
    const model = await new T.GLTFLoader(manager).loadAsync(url);
    subject = model.scene;
    if (!subject) throw Error('Нет сцены glTF');
    const box = new T.Box3().setFromObject(subject);
    const radius = box.getBoundingSphere(new T.Sphere()).radius;
    if (!Number.isFinite(radius) || radius <= 0) throw Error('Нет видимой геометрии');
    const group = new T.Group();
    group.add(subject);
    group.position.copy(box.getCenter(new T.Vector3())).negate();
    const pivot = new T.Group();
    pivot.add(group);
    pivot.scale.setScalar(1/radius);
    scene.add(pivot);
    if (model.animations.length) {
      mixer = new T.AnimationMixer(subject);
      mixer.clipAction(model.animations[0]).play();
    }
    console.log('GLTF_PARSED ' + path);
    if (!gl) return error(unavailable);
    info.textContent = missing.length ? 'Не загружены ресурсы: ' + missing.join(', ') :
      'Вращайте пальцем · масштаб двумя пальцами';
  } else {
    subject = new T.Mesh(new T.TorusKnotGeometry(.62,.17,160,20),
      new T.MeshStandardMaterial({color:0x50e4c3,roughness:.36}));
    scene.add(subject);
  }
  scene.add(new T.HemisphereLight(0xffffff,0x899bbc,2));
  const light = new T.DirectionalLight(0xfff1de,2.4);
  light.position.set(3,5,4);
  scene.add(light);
  const renderer = new T.WebGLRenderer({canvas,context:gl,antialias:true});
  renderer.setPixelRatio(devicePixelRatio);
  const controls = new T.OrbitControls(camera,canvas);
  controls.enableDamping = true;
  function fit() {
    renderer.setSize(innerWidth,innerHeight,false);
    camera.aspect = innerWidth / innerHeight;
    camera.updateProjectionMatrix();
    controls.target.set(0,0,0);
    camera.position.set(0,0,3.2/Math.min(1,camera.aspect));
    controls.update();
  }
  fit();
  addEventListener('resize', fit);
  reset.hidden = false;
  reset.onclick = fit;
  let frames = 0, last = performance.now(), tick = last;
  function draw(now) {
    if (gl.isContextLost()) return;
    const dt = Math.min(.1,(now-tick)/1000);
    tick = now;
    if (mixer) mixer.update(dt);
    if (!path) subject.rotation.y += dt*.6;
    controls.update();
    renderer.render(scene,camera);
    frames++;
    if (now-last >= 750) {
      stats.textContent = Math.round(frames*1000/(now-last)) + ' FPS · ' +
        renderer.info.render.triangles + ' треуг. · ' + renderer.info.memory.textures + ' текстур';
      last = now;
      frames = 0;
    }
    requestAnimationFrame(draw);
  }
  draw(tick);
  console.log('WEBGL_DRAW ' + renderer.info.render.triangles);
}
start().catch(e => error('Ошибка просмотра · ' + e.message));

// Base 0.9 · 64 × 24 cells, six vertices each. Drag to turn.
struct Frame {
    screen: vec4f, // width, height, seconds, delta
    touch: vec4f,  // normalized x, y, down, reserved
}
@group(0) @binding(0) var<uniform> frame: Frame;

struct Vertex {
    @builtin(position) clip: vec4f,
    @location(0) normal: vec3f,
    @location(1) uv: vec2f,
}

fn turn(p: vec3f, a: f32, b: f32) -> vec3f {
    let v = vec3f(p.x, p.y*cos(a)-p.z*sin(a), p.y*sin(a)+p.z*cos(a));
    return vec3f(v.x*cos(b)+v.z*sin(b), v.y, v.z*cos(b)-v.x*sin(b));
}

@vertex fn vs(@builtin(vertex_index) id: u32) -> Vertex {
    let cell = id / 6u;
    let k = id % 6u;
    let u = (f32(cell % 64u) + select(0.,1., k==1u || k==4u || k==5u)) / 64.;
    let v = (f32(cell / 64u) + select(0.,1., k==2u || k==3u || k==5u)) / 24.;
    let a = u*6.2831853;
    let b = v*6.2831853;
    let radial = vec3f(cos(a),sin(a),0.);
    let normal = radial*cos(b) + vec3f(0.,0.,sin(b));
    let time = frame.screen.z;
    let tilt = (frame.touch.y-0.5)*5. + 0.5;
    let spin = (frame.touch.x-0.5)*6. + sin(time*0.7)*0.55;
    let p = turn(radial*0.78 + normal*(0.23+0.05*sin(5.*a+time*2.)),tilt,spin);
    let z = 3.2-p.z;
    let scale = min(frame.screen.x,frame.screen.y)/frame.screen.xy;
    var out: Vertex;
    out.clip = vec4f(p.xy*scale*2.4,z-0.1,z);
    out.normal = turn(normal,tilt,spin);
    out.uv = vec2f(u,v);
    return out;
}

@fragment fn fs(i: Vertex) -> @location(0) vec4f {
    let n = normalize(i.normal);
    let light = normalize(vec3f(0.35,0.8,0.55));
    let diffuse = max(dot(light,n),0.);
    let spec = pow(max(dot(normalize(light+vec3f(0.,0.,1.)),n),0.),36.);
    let wave = 0.5 + 0.5*cos(6.2831853*(i.uv.x*3.+i.uv.y)-frame.screen.z);
    let tint = mix(vec3f(0.32,0.38,1.),vec3f(0.12,1.,0.78),wave);
    return vec4f(tint*(0.32+0.68*diffuse)+vec3f(0.6*spec+frame.touch.z*0.09),1.);
}

//! One renderer per Android render thread. No native pointers cross into user code.
use jni::{
    objects::{JObject, JString},
    sys::jstring,
    JNIEnv,
};
use pollster::block_on;
use raw_window_handle::{AndroidDisplayHandle, AndroidNdkWindowHandle};
use std::{
    cell::RefCell,
    ffi::c_void,
    panic::{catch_unwind, AssertUnwindSafe},
    ptr::NonNull,
};
use wgpu::*;

#[link(name = "android")]
extern "C" {
    fn ANativeWindow_fromSurface(
        env: *mut jni::sys::JNIEnv,
        surface: jni::sys::jobject,
    ) -> *mut c_void;
    fn ANativeWindow_release(window: *mut c_void);
}
struct Window(NonNull<c_void>);
impl Drop for Window {
    fn drop(&mut self) {
        unsafe { ANativeWindow_release(self.0.as_ptr()) }
    }
}

struct Renderer {
    surface: Surface<'static>,
    config: SurfaceConfiguration,
    pipeline: RenderPipeline,
    group: BindGroup,
    params: Buffer,
    depth: TextureView,
    queue: Queue,
    device: Device,
    name: String,
    first: bool,
    // Drop last. The raw handles used by Surface must stay valid through its destruction.
    _window: Window,
}
thread_local! { static STATE: RefCell<Option<Renderer>> = const { RefCell::new(None) }; }

fn depth(device: &Device, config: &SurfaceConfiguration) -> TextureView {
    device
        .create_texture(&TextureDescriptor {
            label: None,
            size: Extent3d {
                width: config.width,
                height: config.height,
                depth_or_array_layers: 1,
            },
            mip_level_count: 1,
            sample_count: 1,
            dimension: TextureDimension::D2,
            format: TextureFormat::Depth24Plus,
            usage: TextureUsages::RENDER_ATTACHMENT,
            view_formats: &[],
        })
        .create_view(&Default::default())
}

impl Renderer {
    fn new(
        env: &JNIEnv,
        target: &JObject,
        backend: Backends,
        width: u32,
        height: u32,
        code: &str,
    ) -> Result<Self, String> {
        let instance = Instance::new(&InstanceDescriptor {
            backends: backend,
            ..Default::default()
        });
        let ptr = unsafe { ANativeWindow_fromSurface(env.get_raw(), target.as_raw()) };
        let window = Window(NonNull::new(ptr).ok_or("ANativeWindow unavailable")?);
        let surface = unsafe {
            instance.create_surface_unsafe(SurfaceTargetUnsafe::RawHandle {
                raw_display_handle: AndroidDisplayHandle::new().into(),
                raw_window_handle: AndroidNdkWindowHandle::new(window.0).into(),
            })
        }
        .map_err(|e| e.to_string())?;
        let adapter = block_on(instance.request_adapter(&RequestAdapterOptions {
            compatible_surface: Some(&surface),
            ..Default::default()
        }))
        .ok_or("No compatible adapter")?;
        let info = adapter.get_info();
        let name = format!(
            "{} · {}",
            if info.backend == Backend::Vulkan {
                "Vulkan"
            } else {
                "OpenGL ES"
            },
            info.name
        );
        let (device, queue) = block_on(adapter.request_device(
            &DeviceDescriptor {
                required_limits:
                    Limits::downlevel_webgl2_defaults().using_resolution(adapter.limits()),
                ..Default::default()
            },
            None,
        ))
        .map_err(|e| e.to_string())?;
        let mut config = surface
            .get_default_config(&adapter, width, height)
            .ok_or("No surface configuration")?;
        if let Some(fmt) = surface
            .get_capabilities(&adapter)
            .formats
            .iter()
            .find(|f| !f.is_srgb())
        {
            config.format = *fmt;
        }
        config.present_mode = PresentMode::Fifo;
        device.push_error_scope(ErrorFilter::Validation);
        let shader = device.create_shader_module(ShaderModuleDescriptor {
            label: Some("project"),
            source: ShaderSource::Wgsl(code.into()),
        });
        if let Some(error) = block_on(device.pop_error_scope()) {
            return Err(error.to_string());
        }
        device.push_error_scope(ErrorFilter::Validation);
        let layout = device.create_bind_group_layout(&BindGroupLayoutDescriptor {
            label: None,
            entries: &[BindGroupLayoutEntry {
                binding: 0,
                visibility: ShaderStages::VERTEX_FRAGMENT,
                ty: BindingType::Buffer {
                    ty: BufferBindingType::Uniform,
                    has_dynamic_offset: false,
                    min_binding_size: BufferSize::new(32),
                },
                count: None,
            }],
        });
        let params = device.create_buffer(&BufferDescriptor {
            label: None,
            size: 32,
            usage: BufferUsages::UNIFORM | BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let group = device.create_bind_group(&BindGroupDescriptor {
            label: None,
            layout: &layout,
            entries: &[BindGroupEntry {
                binding: 0,
                resource: params.as_entire_binding(),
            }],
        });
        let pipeline_layout = device.create_pipeline_layout(&PipelineLayoutDescriptor {
            label: None,
            bind_group_layouts: &[&layout],
            push_constant_ranges: &[],
        });
        let pipeline = device.create_render_pipeline(&RenderPipelineDescriptor {
            label: None,
            layout: Some(&pipeline_layout),
            vertex: VertexState {
                module: &shader,
                entry_point: Some("vs"),
                buffers: &[],
                compilation_options: Default::default(),
            },
            fragment: Some(FragmentState {
                module: &shader,
                entry_point: Some("fs"),
                compilation_options: Default::default(),
                targets: &[Some(ColorTargetState {
                    format: config.format,
                    blend: Some(BlendState::ALPHA_BLENDING),
                    write_mask: ColorWrites::ALL,
                })],
            }),
            primitive: Default::default(),
            multisample: Default::default(),
            multiview: None,
            cache: None,
            depth_stencil: Some(DepthStencilState {
                format: TextureFormat::Depth24Plus,
                depth_write_enabled: true,
                depth_compare: CompareFunction::LessEqual,
                stencil: Default::default(),
                bias: Default::default(),
            }),
        });
        if let Some(error) = block_on(device.pop_error_scope()) {
            return Err(error.to_string());
        }
        surface.configure(&device, &config);
        let depth = depth(&device, &config);
        Ok(Self {
            surface,
            config,
            pipeline,
            group,
            params,
            depth,
            queue,
            device,
            name,
            first: true,
            _window: window,
        })
    }

    fn draw(
        &mut self,
        values: [f32; 8],
        vertices: u32,
        instances: u32,
    ) -> Result<Option<String>, String> {
        let (w, h) = (values[0] as u32, values[1] as u32);
        if (w, h) != (self.config.width, self.config.height) {
            self.config.width = w;
            self.config.height = h;
            self.surface.configure(&self.device, &self.config);
            self.depth = depth(&self.device, &self.config);
        }
        let frame = match self.surface.get_current_texture() {
            Ok(frame) => frame,
            Err(SurfaceError::Timeout) => return Ok(None),
            Err(SurfaceError::Outdated | SurfaceError::Lost) => {
                self.surface.configure(&self.device, &self.config);
                return Ok(None);
            }
            Err(e) => return Err(e.to_string()),
        };
        let view = frame.texture.create_view(&Default::default());
        let mut bytes = [0u8; 32];
        for (pair, v) in bytes.chunks_exact_mut(4).zip(values) {
            pair.copy_from_slice(&v.to_ne_bytes())
        }
        self.queue.write_buffer(&self.params, 0, &bytes);
        let mut encoder = self.device.create_command_encoder(&Default::default());
        {
            let mut pass = encoder.begin_render_pass(&RenderPassDescriptor {
                label: None,
                timestamp_writes: None,
                occlusion_query_set: None,
                color_attachments: &[Some(RenderPassColorAttachment {
                    view: &view,
                    resolve_target: None,
                    ops: Operations {
                        load: LoadOp::Clear(Color {
                            r: 0.035,
                            g: 0.06,
                            b: 0.11,
                            a: 1.,
                        }),
                        store: StoreOp::Store,
                    },
                })],
                depth_stencil_attachment: Some(RenderPassDepthStencilAttachment {
                    view: &self.depth,
                    depth_ops: Some(Operations {
                        load: LoadOp::Clear(1.),
                        store: StoreOp::Discard,
                    }),
                    stencil_ops: None,
                }),
            });
            pass.set_pipeline(&self.pipeline);
            pass.set_bind_group(0, &self.group, &[]);
            pass.draw(0..vertices, 0..instances);
        }
        self.queue.submit([encoder.finish()]);
        frame.present();
        Ok(std::mem::take(&mut self.first).then(|| format!("OK {}", self.name)))
    }
}

fn guarded<T>(f: impl FnOnce() -> Result<T, String>) -> Result<T, String> {
    catch_unwind(AssertUnwindSafe(f)).unwrap_or_else(|e| {
        Err(e
            .downcast_ref::<String>()
            .cloned()
            .or_else(|| e.downcast_ref::<&str>().map(|s| s.to_string()))
            .unwrap_or_else(|| "GPU error".into()))
    })
}

#[no_mangle]
pub extern "system" fn Java_dev_base_GpuView_render(
    mut env: JNIEnv,
    _this: JObject,
    target: JObject,
    source: JString,
    backend: i32,
    width: i32,
    height: i32,
    time: f32,
    dt: f32,
    x: f32,
    y: f32,
    pressed: f32,
    vertices: i32,
    instances: i32,
) -> jstring {
    let result = guarded(|| {
        STATE.with(|state| {
            let mut slot = state.borrow_mut();
            if !source.is_null() {
                *slot = None;
                let code: String = env.get_string(&source).map_err(|e| e.to_string())?.into();
                let options: &[Backends] = match backend {
                    1 => &[Backends::VULKAN],
                    2 => &[Backends::GL],
                    _ => &[Backends::VULKAN, Backends::GL],
                };
                let mut errors = Vec::new();
                for &kind in options {
                    match guarded(|| {
                        Renderer::new(&env, &target, kind, width as u32, height as u32, &code)
                    }) {
                        Ok(renderer) => {
                            *slot = Some(renderer);
                            break;
                        }
                        Err(e) => errors.push(format!("{kind:?} · {e}")),
                    }
                }
                if slot.is_none() {
                    return Err(errors.join("\n"));
                }
            }
            slot.as_mut().ok_or("Renderer closed")?.draw(
                [width as f32, height as f32, time, dt, x, y, pressed, 0.],
                vertices as u32,
                instances as u32,
            )
        })
    });
    let text = match result {
        Ok(None) => return std::ptr::null_mut(),
        Ok(Some(s)) => s,
        Err(e) => format!("ERR {e}"),
    };
    env.new_string(text)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_dev_base_GpuView_releaseGpu(_: JNIEnv, _: JObject) {
    let _ = guarded(|| {
        STATE.with(|state| *state.borrow_mut() = None);
        Ok(())
    });
}

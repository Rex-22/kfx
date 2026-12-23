//! The same as `samples/sprites --bench`, with wgpu. It uses the shader that the build of that sample makes.
//! `--draws=N` splits the sprites into N draws.

use std::time::Instant;
use wgpu::util::DeviceExt;

const WIDTH: u32 = 1280;
const HEIGHT: u32 = 720;
const COUNT: usize = 100_000;
const SPRITE: f32 = 8.0;
const ATLAS: u32 = 32;
const FRAMES_IN_FLIGHT: usize = 2;
const FORMAT: wgpu::TextureFormat = wgpu::TextureFormat::Rgba8UnormSrgb;

fn main() {
    let draws = std::env::args().find_map(|it| it.strip_prefix("--draws=")?.parse().ok()).unwrap_or(1usize);
    let mut descriptor = wgpu::InstanceDescriptor::new_without_display_handle();
    descriptor.backends = wgpu::Backends::VULKAN;
    descriptor.flags = wgpu::InstanceFlags::empty();
    let instance = wgpu::Instance::new(descriptor);
    let adapter = pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions {
        power_preference: wgpu::PowerPreference::HighPerformance,
        ..Default::default()
    }))
    .unwrap();
    let (device, queue) = pollster::block_on(adapter.request_device(&Default::default())).unwrap();

    let mut random = 1u32;
    let mut next = || {
        random ^= random << 13;
        random ^= random >> 17;
        random ^= random << 5;
        random as f32 / u32::MAX as f32
    };
    let mut x: Vec<f32> = (0..COUNT).map(|_| next() * (WIDTH as f32 - SPRITE)).collect();
    let mut y: Vec<f32> = (0..COUNT).map(|_| next() * (HEIGHT as f32 - SPRITE)).collect();
    let mut speed_x: Vec<f32> = (0..COUNT).map(|_| next() * 4.0 - 2.0).collect();
    let mut speed_y: Vec<f32> = (0..COUNT).map(|_| next() * 4.0 - 2.0).collect();

    let texture = |size: (u32, u32), usage| wgpu::TextureDescriptor {
        label: None,
        size: wgpu::Extent3d { width: size.0, height: size.1, depth_or_array_layers: 1 },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: FORMAT,
        usage,
        view_formats: &[],
        texture_binding_view_dimension: None,
    };
    let center = (ATLAS - 1) as f32 / 2.0;
    let circle: Vec<u8> = (0..ATLAS * ATLAS)
        .flat_map(|i| {
            let distance = ((i % ATLAS) as f32 - center).hypot((i / ATLAS) as f32 - center);
            [255, 255, 255, if distance <= center { 255 } else { 0 }]
        })
        .collect();
    let atlas = device
        .create_texture_with_data(
            &queue,
            &texture((ATLAS, ATLAS), wgpu::TextureUsages::TEXTURE_BINDING),
            Default::default(),
            &circle,
        )
        .create_view(&Default::default());
    let target = device
        .create_texture(&texture((WIDTH, HEIGHT), wgpu::TextureUsages::RENDER_ATTACHMENT))
        .create_view(&Default::default());
    let buffer = |size, usage| {
        device.create_buffer(&wgpu::BufferDescriptor {
            label: None,
            size,
            usage: usage | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        })
    };
    let sprites = buffer(COUNT as u64 * 32, wgpu::BufferUsages::STORAGE);
    let camera = buffer(80, wgpu::BufferUsages::UNIFORM);
    let sampler = device.create_sampler(&wgpu::SamplerDescriptor {
        mag_filter: wgpu::FilterMode::Linear,
        min_filter: wgpu::FilterMode::Linear,
        ..Default::default()
    });

    let module = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: None,
        source: wgpu::ShaderSource::Wgsl(
            include_str!("../../../samples/sprites/build/slang/SpriteShader.wgsl").into(),
        ),
    });
    let pipeline = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: None,
        layout: None,
        vertex: wgpu::VertexState {
            module: &module,
            entry_point: Some("vertexMain"),
            compilation_options: Default::default(),
            buffers: &[],
        },
        primitive: Default::default(),
        depth_stencil: None,
        multisample: Default::default(),
        fragment: Some(wgpu::FragmentState {
            module: &module,
            entry_point: Some("fragmentMain"),
            compilation_options: Default::default(),
            targets: &[Some(wgpu::ColorTargetState {
                format: FORMAT,
                blend: Some(wgpu::BlendState::ALPHA_BLENDING),
                write_mask: wgpu::ColorWrites::ALL,
            })],
        }),
        multiview_mask: None,
        cache: None,
    });
    let entry = |binding, resource| wgpu::BindGroupEntry { binding, resource };
    let group = device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: None,
        layout: &pipeline.get_bind_group_layout(0),
        entries: &[
            entry(0, camera.as_entire_binding()),
            entry(1, sprites.as_entire_binding()),
            entry(2, wgpu::BindingResource::TextureView(&atlas)),
            entry(3, wgpu::BindingResource::Sampler(&sampler)),
        ],
    });
    let mut uniforms = [0f32; 20];
    uniforms[0] = 2.0 / WIDTH as f32;
    uniforms[5] = 2.0 / HEIGHT as f32;
    uniforms[10] = 1.0;
    uniforms[12] = -1.0;
    uniforms[13] = -1.0;
    uniforms[15] = 1.0;

    let mut submissions = std::collections::VecDeque::new();
    let mut draw = || {
        if submissions.len() == FRAMES_IN_FLIGHT {
            let submission_index = submissions.pop_front().flatten();
            device.poll(wgpu::PollType::Wait { submission_index, timeout: None }).unwrap();
        }
        let start = Instant::now();
        {
            let size = std::num::NonZero::new(COUNT as u64 * 32).unwrap();
            let mut view = queue.write_buffer_with(&sprites, 0, size).unwrap();
            let elements = view.slice(..).into_chunks::<32>().0;
            for (i, element) in elements.into_iter().enumerate() {
                x[i] += speed_x[i];
                y[i] += speed_y[i];
                if x[i] < 0.0 || x[i] > WIDTH as f32 - SPRITE {
                    speed_x[i] = -speed_x[i];
                }
                if y[i] < 0.0 || y[i] > HEIGHT as f32 - SPRITE {
                    speed_y[i] = -speed_y[i];
                }
                let red = (i & 255) as f32 / 255.0;
                let green = (i >> 8 & 255) as f32 / 255.0;
                element.write(bytemuck::cast([x[i], y[i], SPRITE, SPRITE, red, green, 1.0f32, 1.0]));
            }
        }
        queue.write_buffer(&camera, 0, bytemuck::cast_slice(&uniforms));
        let mut encoder = device.create_command_encoder(&Default::default());
        {
            let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                    view: &target,
                    depth_slice: None,
                    resolve_target: None,
                    ops: wgpu::Operations {
                        load: wgpu::LoadOp::Clear(wgpu::Color::BLACK),
                        store: wgpu::StoreOp::Store,
                    },
                })],
                ..Default::default()
            });
            pass.set_pipeline(&pipeline);
            pass.set_bind_group(0, &group, &[]);
            let count = (COUNT / draws) as u32;
            for i in 0..draws as u32 {
                pass.draw(0..6, i * count..(i + 1) * count);
            }
        }
        submissions.push_back(queue.submit([encoder.finish()]));
        start.elapsed()
    };
    for _ in 0..200 {
        draw();
    }
    let start = Instant::now();
    let mut times: Vec<_> = (0..1000).map(|_| draw().as_micros()).collect();
    let total = start.elapsed().as_micros() / 1000;
    times.sort();
    println!("wgpu, {draws} draws: {total} us per frame, CPU median {} us, 99th percentile {} us", times[500], times[990]);
}

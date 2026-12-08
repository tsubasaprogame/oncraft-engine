//! Offscreen HDR color target.
//!
//! The renderer always owns one `Rgba16Float` texture sized exactly like the
//! frame target. Only the opt-in HDR path binds it as the 3D color attachment;
//! the default sRGB path never reads or writes it, so its mere presence cannot
//! change existing pixels. [`HdrTarget`] is deliberately independent of the
//! render graph: `hdr-color` is an external resource because the texture lives
//! across the frame and is written by several passes through load/store.

pub const HDR_FORMAT: wgpu::TextureFormat = wgpu::TextureFormat::Rgba16Float;

/// Descriptor for the offscreen linear HDR target.
///
/// `RENDER_ATTACHMENT` lets sky/scene/clouds/ships/pbr write linear radiance;
/// `TEXTURE_BINDING` lets the tonemap fullscreen pass sample it. Readback is
/// intentionally absent: the final tonemapped frame is the only public output.
pub(crate) fn hdr_texture_descriptor(width: u32, height: u32) -> wgpu::TextureDescriptor<'static> {
    wgpu::TextureDescriptor {
        label: Some("oncraft-hdr-color"),
        size: wgpu::Extent3d {
            width,
            height,
            depth_or_array_layers: 1,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: HDR_FORMAT,
        usage: wgpu::TextureUsages::RENDER_ATTACHMENT
            | wgpu::TextureUsages::TEXTURE_BINDING
            | wgpu::TextureUsages::COPY_SRC,
        view_formats: &[],
    }
}

/// GPU HDR target: texture plus its default view.
pub(crate) struct HdrTarget {
    texture: wgpu::Texture,
    view: wgpu::TextureView,
    size: [u32; 2],
}

impl HdrTarget {
    pub(crate) fn new(device: &wgpu::Device, width: u32, height: u32) -> Self {
        let texture = device.create_texture(&hdr_texture_descriptor(width, height));
        let view = texture.create_view(&wgpu::TextureViewDescriptor::default());
        Self {
            texture,
            view,
            size: [width, height],
        }
    }

    pub(crate) fn texture(&self) -> &wgpu::Texture {
        &self.texture
    }

    pub(crate) fn view(&self) -> &wgpu::TextureView {
        &self.view
    }

    pub(crate) fn size(&self) -> [u32; 2] {
        self.size
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hdr_target_is_rgba16_float_at_the_frame_extent() {
        let descriptor = hdr_texture_descriptor(1920, 1080);
        assert_eq!(HDR_FORMAT, descriptor.format);
        assert_eq!(wgpu::TextureFormat::Rgba16Float, descriptor.format);
        assert_eq!(1920, descriptor.size.width);
        assert_eq!(1080, descriptor.size.height);
        assert_eq!(1, descriptor.mip_level_count);
        assert_eq!(1, descriptor.sample_count);
        assert!(descriptor
            .usage
            .contains(wgpu::TextureUsages::RENDER_ATTACHMENT));
        assert!(descriptor
            .usage
            .contains(wgpu::TextureUsages::TEXTURE_BINDING));
        assert!(
            descriptor.usage.contains(wgpu::TextureUsages::COPY_SRC),
            "water SSR resolves the HDR colour with a raw texture copy"
        );
        assert!(
            !descriptor.usage.contains(wgpu::TextureUsages::COPY_DST),
            "the HDR target is a render/read source, not a copy destination"
        );
    }
}

# Texture Fusion AI

Android texture remastering project for GTA SA mobile.

## Engineering requirements
- Import DAT and TOC using Android Storage Access Framework; never overwrite originals.
- Validate record boundaries, codec, dimensions, mipmaps and alpha before enabling export.
- Preserve unselected records byte-for-byte and protect custom vehicle and character textures.
- Local super-resolution: evaluate Real-ESRGAN with NCNN/Vulkan and CPU fallback.
- Online material suggestions: evaluate ambientCG and Poly Haven CC0 catalogs; require approval for replacements by default.
- Batch processing with cancellation, checkpointing and memory limits.
- Separate application ID and signing configuration; no secrets committed.

## Status
Initial project specification only. Binary codec, Android UI, AI inference and APK build are not implemented or validated yet.

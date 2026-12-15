# SONORA design system

SonoraTheme and SonoraTypography define dark surfaces, light text, gold emphasis and tabular numbers. GlassTokens defines dock spacing, shapes, shadow, tint timing and rim weight. The mini-player grows with text scale and gives transport controls 48 dp targets.

The dock samples a shared catalog graphics layer at reduced resolution. API 31 supports blur and API 33 adds lens effects. The rim uses cached drawing resources. A bounded cache retains up to 24 sampled palettes and small color washes by bitmap generation ID.

Settings → Reduced effects uses solid surfaces, removes backdrop capture and skips expensive player and lyric effects. Devices below API 31 use this fallback automatically. The setting persists independently of playback.

## Redmi 2312DRA50G · Phase 6 debug sample

After a 1,656 ms cold launch, we reset gfxinfo and scrolled Home four times. Android reported 3 janky frames out of 662 (0.45%), frame p50/p95/p99 of 15/24/65 ms and GPU p50/p95 of 8/12 ms. Total PSS was 198,365 KiB including 61,552 KiB graphics. The legacy jank counter was 59.21%. The sample exceeds the 8 ms p95 target and does not establish sustained 120 Hz performance.

All 77 app unit tests passed. Three device checks passed for artwork contrast and cache reuse, dock navigation with player transitions, and rapid tab reversal.

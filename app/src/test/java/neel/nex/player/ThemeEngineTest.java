package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import neel.nex.player.modules.host.ModuleHost;

/** Theme engine guards: contrast guard keeps text readable,
 *  dark red palette passes untouched, unreadable palettes are
 *  corrected, text remap roles are sane, and the 5.0.16 generic
 *  spec (mode/blur/icon slots) normalises,
 *  legacy launcher shim always defaults, glass alpha
 *  stays contrast-safe, blur math is sane. */
public class ThemeEngineTest {
    @Test public void darkPalettePassesGuard() {
        ModuleHost.Palette p = new ModuleHost.Palette(
                0xFF0D1017, 0xFF1C1016, 0xFFF5E9DC, 0xFFD8B4AC,
                0xFFC1272D, 0xFFFF5A5F, 0xFF6E2430, 0xFF3A1218, 0xFFFFF3E6);
        ModuleHost.Palette g = ThemeEngine.guardPalette(p);
        assertEquals(p.text, g.text);
        assertEquals(p.secondary, g.secondary);
        assertEquals(p.onAccent, g.onAccent);
        assertTrue(ThemeEngine.contrastRatio(g.text, g.surface) >= 4.5);
        assertTrue(ThemeEngine.contrastRatio(g.text, g.background) >= 4.5);
    }

    @Test public void unreadablePaletteIsCorrected() {
        // Dark text on dark surface, dark on-accent on dark accent.
        ModuleHost.Palette p = new ModuleHost.Palette(
                0xFF101010, 0xFF181818, 0xFF202020, 0xFF282828,
                0xFF301010, 0xFF381818, 0xFF404040, 0xFF201010, 0xFF181818);
        ModuleHost.Palette g = ThemeEngine.guardPalette(p);
        assertTrue(ThemeEngine.contrastRatio(g.text, g.surface) >= 4.5);
        assertTrue(ThemeEngine.contrastRatio(g.secondary, g.surface) >= 3.0);
        assertTrue(ThemeEngine.contrastRatio(g.onAccent, g.accent) >= 4.5);
        assertTrue(ThemeEngine.contrastRatio(g.focus, g.surface) >= 3.0);
    }

    @Test public void lightPaletteGetsInkText() {
        ModuleHost.Palette p = new ModuleHost.Palette(
                0xFFF4EFE8, 0xFFFFFFFF, 0xFFEEEEEE, 0xFFF0F0F0,
                0xFFEA9897, 0xFFF0C0C0, 0xFFE5D9CC, 0xFFF7E3E2, 0xFFFFFFFF);
        ModuleHost.Palette g = ThemeEngine.guardPalette(p);
        assertTrue(ThemeEngine.contrastRatio(g.text, g.surface) >= 4.5);
        assertTrue(ThemeEngine.luminance(g.text) < 0.05);
    }

    @Test public void remapTextRoles() {
        ModuleHost.Palette p = new ModuleHost.Palette(
                0xFF0D1017, 0xFF1C1016, 0xFFF5E9DC, 0xFFD8B4AC,
                0xFFC1272D, 0xFFFF5A5F, 0xFF6E2430, 0xFF3A1218, 0xFFFFF3E6);
        assertEquals(p.focus, ThemeDecor.remapText(0xFF1565C0, p)); // blue accent
        assertEquals(p.text, ThemeDecor.remapText(0xFF212121, p));  // near-black
        assertEquals(p.text, ThemeDecor.remapText(0xFFFFFFFF, p));  // white
    }

    private static ModuleHost.Palette darkPalette() {
        return new ModuleHost.Palette(
                0xFF0D1017, 0xFF1C1016, 0xFFF5E9DC, 0xFFD8B4AC,
                0xFFC1272D, 0xFFFF5A5F, 0xFF6E2430, 0xFF3A1218, 0xFFFFF3E6);
    }

    @Test public void specDefaultsAndNormalization() {
        // Pre-5.0.16 constructor: blur, mild intensity, host icons,
        // legacy launcher shim default — installed themes keep working.
        ModuleHost.ThemeSpec old = new ModuleHost.ThemeSpec(
                "t", "T", darkPalette(), "wallpaper.jpg", "", 20);
        assertEquals(ModuleHost.ThemeSpec.MODE_BLUR, old.mode);
        assertEquals(35, old.blurIntensity);
        assertEquals("", old.refreshIconAsset);
        assertEquals("", old.navModulesIconAsset);
        assertEquals(ModuleHost.ThemeSpec.LAUNCHER_DEFAULT, old.launcherAlias);

        ModuleHost.ThemeSpec spec = new ModuleHost.ThemeSpec.Builder(
                "t", "T", darkPalette())
                .mode(" SOLID ").blurIntensity(250)
                .refreshIcon(" refresh.png ").navHomeIcon("home.png")
                .launcherAlias("anything").build();
        assertEquals(ModuleHost.ThemeSpec.MODE_SOLID, spec.mode);
        assertEquals(100, spec.blurIntensity);
        assertEquals("refresh.png", spec.refreshIconAsset);
        assertEquals("home.png", spec.navHomeIconAsset);
        assertEquals("", spec.navVideosIconAsset);
        assertEquals(ModuleHost.ThemeSpec.LAUNCHER_DEFAULT, spec.launcherAlias);

        // Maker typos never reach the host unnormalised.
        ModuleHost.ThemeSpec typo = new ModuleHost.ThemeSpec.Builder(
                "t", "T", darkPalette())
                .mode("glassy").blurIntensity(-5)
                .launcherAlias("dragon").build();
        assertEquals(ModuleHost.ThemeSpec.MODE_BLUR, typo.mode);
        assertEquals(0, typo.blurIntensity);
        assertEquals(ModuleHost.ThemeSpec.LAUNCHER_DEFAULT, typo.launcherAlias);
        // Legacy shim only: every value defaults, nothing applies.
        assertEquals(ModuleHost.ThemeSpec.LAUNCHER_DEFAULT,
                ModuleHost.ThemeSpec.normalizeLauncher("anything"));
        assertEquals(ModuleHost.ThemeSpec.LAUNCHER_DEFAULT,
                ModuleHost.ThemeSpec.normalizeLauncher(null));
    }

    @Test public void glassAlphaContrastSafe() {
        ModuleHost.Palette p = ThemeEngine.guardPalette(darkPalette());
        // Solid mode is always opaque.
        assertEquals(0xFF, ThemeEngine.glassAlpha(p, false, 100, 0xA6));
        // Blur mode: glassier as intensity rises, never unreadable.
        int low = ThemeEngine.glassAlpha(p, true, 0, 0xA6);
        int high = ThemeEngine.glassAlpha(p, true, 100, 0xA6);
        assertTrue(high <= low);
        for (int intensity = 0; intensity <= 100; intensity += 10) {
            int alpha = ThemeEngine.glassAlpha(p, true, intensity, 0xA6);
            int effective = ThemeEngine.blendOver(p.surface, p.background, alpha);
            assertTrue("intensity " + intensity,
                    ThemeEngine.contrastRatio(p.text, effective) >= 4.5);
            assertTrue("intensity " + intensity,
                    ThemeEngine.contrastRatio(p.secondary, effective) >= 3.0);
        }
        // A surface barely lighter than its background with pale
        // text must be pushed near-opaque, not left glassy.
        ModuleHost.Palette tricky = new ModuleHost.Palette(
                0xFF777777, 0xFF888888, 0xFFFFFFFF, 0xFFF0F0F0,
                0xFFC1272D, 0xFFFF5A5F, 0xFF6E2430, 0xFF3A1218, 0xFFFFF3E6);
        int alpha = ThemeEngine.glassAlpha(tricky, true, 100, 0xA6);
        int effective = ThemeEngine.blendOver(
                tricky.surface, tricky.background, alpha);
        assertTrue(ThemeEngine.contrastRatio(tricky.text, effective) >= 4.5
                || alpha == 0xFF);
    }

    @Test public void blurMath() {
        assertEquals(0, ThemeBlur.layerAlpha(0));
        assertEquals(255, ThemeBlur.layerAlpha(100));
        // 5.0.20 perceptual mapping: 0 sharp, low slight, 65
        // frosted with subject visible, 100 heavy; style scales
        // radius only; scrim stays light so a light palette
        // cannot wash the wallpaper white.
        assertEquals(0f, ThemeBlur.radiusDp(0), 0.001f);
        assertTrue(ThemeBlur.radiusDp(10) < 2f);
        assertTrue(ThemeBlur.radiusDp(25) < 5f);
        assertTrue(ThemeBlur.radiusDp(65) > 12f
                && ThemeBlur.radiusDp(65) < 19f);
        assertEquals(30f, ThemeBlur.radiusDp(100), 0.001f);
        assertTrue(ThemeBlur.radiusPx(65, 2.75f, 1.35f)
                < ThemeBlur.radiusPx(100, 2.75f, 1f));
        assertEquals(255, ThemeBlur.layerAlpha(10));
        int[] scrim = ThemeBlur.scrimAlphas(65, true);
        assertTrue(scrim[0] <= 0x1F && scrim[1] <= 0x0D
                && scrim[2] <= 0x33);
        assertTrue(ThemeBlur.scrimAlphas(0, true)[2]
                > ThemeBlur.scrimAlphas(100, true)[2]);
        assertTrue(ThemeBlur.boxRadius(65) < ThemeBlur.boxRadius(100));
        assertTrue(ThemeBlur.radiusPx(100, 2f) > ThemeBlur.radiusPx(50, 2f));
        assertTrue(ThemeBlur.radiusPx(50, 2f) > 0f);
        assertEquals(0f, ThemeBlur.radiusPx(0, 2f), 0.001f);
        // Box blur: a single bright pixel spreads and dims, a flat
        // field stays flat, alpha is preserved.
        int[] px = new int[25];
        java.util.Arrays.fill(px, 0xFF000000);
        px[12] = 0xFFFFFFFF;
        int[] blurred = ThemeBlur.boxBlurPixels(px, 5, 5, 1);
        assertTrue((blurred[12] & 0xFF) < 255);
        assertTrue((blurred[11] & 0xFF) > 0);
        assertEquals(0xFF, blurred[12] >>> 24);
        int[] flat = new int[9];
        java.util.Arrays.fill(flat, 0xFF336699);
        assertEquals(0xFF336699, ThemeBlur.boxBlurPixels(flat, 3, 3, 2)[4]);
    }

    @Test public void remapTextIdempotent() {
        ModuleHost.Palette p = darkPalette();
        assertEquals(p.secondary, ThemeDecor.remapText(p.secondary, p));
        assertEquals(p.text, ThemeDecor.remapText(p.text, p));
        assertEquals(p.focus, ThemeDecor.remapText(p.focus, p));
    }

    @Test public void userThemeSpecAndValidation() {
        // 5.0.18 neutral builder spec: blur style/header/invert/nav
        // normalise; defaults keep old themes unchanged.
        ModuleHost.ThemeSpec spec = new ModuleHost.ThemeSpec.Builder(
                "user-theme", "My Theme", darkPalette())
                .wallpaper("user").headerIcon("user")
                .blurStyle(" DEEP ").refreshInvert(true)
                .navColor(0xFF202028).build();
        assertEquals(ModuleHost.ThemeSpec.BLUR_DEEP, spec.blurStyle);
        assertEquals("user", spec.headerIconAsset);
        assertTrue(spec.refreshInvert);
        assertEquals(0xFF202028, spec.navColor);
        ModuleHost.ThemeSpec typo = new ModuleHost.ThemeSpec.Builder(
                "t", "T", darkPalette()).blurStyle("glassy").build();
        assertEquals(ModuleHost.ThemeSpec.BLUR_FROST, typo.blurStyle);
        assertEquals("", typo.headerIconAsset);
        assertTrue(ThemeEngine.blurStyleFactor("soft")
                < ThemeEngine.blurStyleFactor("frost"));
        assertTrue(ThemeEngine.blurStyleFactor("deep")
                > ThemeEngine.blurStyleFactor("frost"));

        // User image gate: magic bytes, never extension/MIME.
        byte[] png = new byte[64];
        png[0] = (byte) 0x89; png[1] = 'P'; png[2] = 'N'; png[3] = 'G';
        assertEquals("png", ThemeEngine.imageKind(png));
        byte[] jpg = new byte[64];
        jpg[0] = (byte) 0xFF; jpg[1] = (byte) 0xD8; jpg[2] = (byte) 0xFF;
        assertEquals("jpeg", ThemeEngine.imageKind(jpg));
        assertEquals(null, ThemeEngine.imageKind(new byte[64]));
        assertTrue(ThemeEngine.userImageSizeOk("header", png));
        byte[] hugeIcon = new byte[ThemeEngine.MAX_ICON_BYTES + 1];
        System.arraycopy(png, 0, hugeIcon, 0, 4);
        assertTrue(!ThemeEngine.userImageSizeOk("header", hugeIcon));
        assertTrue(ThemeEngine.userImageSizeOk("wallpaper", hugeIcon));

        // Nav colour guard: 0 stays surface-default; a nav colour
        // that would hide focus/secondary labels is blended safe.
        ModuleHost.Palette p = ThemeEngine.guardPalette(darkPalette());
        assertEquals(0, ThemeEngine.guardNavColor(p, 0));
        int guarded = ThemeEngine.guardNavColor(p, p.focus);
        assertTrue(ThemeEngine.contrastRatio(p.focus, guarded) >= 3.0);
        assertTrue(ThemeEngine.contrastRatio(p.secondary, guarded) >= 3.0);
    }

    @Test public void userAssetsNormalizeInsteadOfRefuse() {
        assertTrue(ThemeUserAssets.needsNormalize(
                "navModules", 1000, 4000, 3000));
        assertTrue(ThemeUserAssets.needsNormalize(
                "header", ThemeEngine.MAX_ICON_BYTES + 1, 512, 512));
        assertTrue(!ThemeUserAssets.needsNormalize(
                "navSettings", 11834, 360, 360));
        assertTrue(!ThemeUserAssets.needsNormalize(
                "wallpaper", 55569, 736, 1104));
        int[] d = ThemeUserAssets.scaledDims("navModules", 4000, 3000);
        assertEquals(1024, d[0]); assertEquals(768, d[1]);
        int[] w = ThemeUserAssets.scaledDims("wallpaper", 736, 1104);
        assertEquals(736, w[0]); assertEquals(1104, w[1]);
        java.util.Map<String, byte[]> bad = new java.util.HashMap<>();
        bad.put("navModules", new byte[64]);
        ThemeUserAssets.Result r = ThemeUserAssets.normalize(bad);
        assertTrue(r.error != null
                && r.error.contains("Nav \u00b7 Modules icon"));
        java.util.Map<String, byte[]> unknown = new java.util.HashMap<>();
        unknown.put("bogus", new byte[64]);
        assertTrue(ThemeUserAssets.normalize(unknown).error
                .contains("bogus"));
        // Drawer slot removed: unknown slots are refused by name.
        assertTrue(!ThemeUserAssets.knownSlot("drawer"));
        assertEquals(null, ThemeUserAssets.normalize(
                new java.util.HashMap<>()).error);
    }
}

package com.gto.ae.client.gui.crafting;

import java.io.File;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexSorting;

import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;

import appeng.core.AELog;

/**
 * Offscreen tiled framebuffer exporter for saving an entire crafting tree as a high-resolution PNG screenshot, modeled
 * after GTNH's {@code GuiCraftingTree.saveScreenshot()}.
 */
public final class CraftingTreeScreenshot {

    private static final int SCREENSHOT_ZOOM = 2;
    private static final int PADDING = 16;
    private static final long MAX_OUTPUT_PIXELS = 64_000_000L;
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss",
            Locale.ROOT);

    @FunctionalInterface
    public interface ContentDrawer {
        void draw(GuiGraphics guiGraphics);
    }

    private CraftingTreeScreenshot() {
    }

    public static void captureAndSave(int minX, int minY, int maxX, int maxY, ContentDrawer drawer) {
        var mc = Minecraft.getInstance();
        int worldW = Math.max(1, maxX - minX);
        int worldH = Math.max(1, maxY - minY);

        int zoom = SCREENSHOT_ZOOM;
        int imgW = zoom * (worldW + PADDING * 2);
        int imgH = zoom * (worldH + PADDING * 2);
        while ((long) imgW * (long) imgH > MAX_OUTPUT_PIXELS && zoom > 1) {
            zoom--;
            imgW = zoom * (worldW + PADDING * 2);
            imgH = zoom * (worldH + PADDING * 2);
        }
        while ((long) imgW * (long) imgH > MAX_OUTPUT_PIXELS) {
            if (imgW >= imgH) {
                imgW /= 2;
            } else {
                imgH /= 2;
            }
        }

        int maxTex = Math.max(512, Math.min(4096, GL11.glGetInteger(GL11.GL_MAX_TEXTURE_SIZE) / 2));
        int xChunks = (imgW + maxTex - 1) / maxTex;
        int yChunks = (imgH + maxTex - 1) / maxTex;
        int fbW = Math.min(imgW, maxTex);
        int fbH = Math.min(imgH, maxTex);

        File screenshotsDir = new File(mc.gameDirectory, "screenshots");
        if (!screenshotsDir.exists() && !screenshotsDir.mkdirs()) {
            sendChat(mc, Component.translatable("screenshot.failure", "Failed to create screenshots directory"));
            return;
        }

        TextureTarget fb = null;
        try (var outImg = new NativeImage(imgW, imgH, false)) {
            fb = new TextureTarget(fbW, fbH, true, Minecraft.ON_OSX);

            RenderSystem.backupProjectionMatrix();
            var ortho = new Matrix4f().setOrtho(0f, fbW / (float) zoom, fbH / (float) zoom, 0f, 1000f, 3000f);
            RenderSystem.setProjectionMatrix(ortho, VertexSorting.ORTHOGRAPHIC_Z);

            var mv = RenderSystem.getModelViewStack();
            mv.pushPose();
            mv.setIdentity();
            mv.translate(0f, 0f, -2000f);
            RenderSystem.applyModelViewMatrix();

            var guiGraphics = new GuiGraphics(mc, mc.renderBuffers().bufferSource());
            fb.bindWrite(true);

            for (int xc = 0; xc < xChunks; xc++) {
                int xStart = xc * maxTex;
                int xChunkW = Math.min(maxTex, imgW - xStart);
                for (int yc = 0; yc < yChunks; yc++) {
                    int yStart = yc * maxTex;
                    int yChunkH = Math.min(maxTex, imgH - yStart);

                    RenderSystem.clearColor(0.082f, 0.086f, 0.106f, 1.0f);
                    RenderSystem.clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);

                    var pose = guiGraphics.pose();
                    pose.pushPose();
                    pose.translate(PADDING - minX - xStart / (float) zoom, PADDING - minY - yStart / (float) zoom, 0f);
                    drawer.draw(guiGraphics);
                    guiGraphics.flush();
                    pose.popPose();

                    try (var tileImg = new NativeImage(fbW, fbH, false)) {
                        RenderSystem.bindTexture(fb.getColorTextureId());
                        tileImg.downloadTexture(0, false);
                        tileImg.flipY();
                        for (int y = 0; y < yChunkH; y++) {
                            for (int x = 0; x < xChunkW; x++) {
                                outImg.setPixelRGBA(x + xStart, y + yStart, tileImg.getPixelRGBA(x, y));
                            }
                        }
                    }
                }
            }

            mv.popPose();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.restoreProjectionMatrix();

            String date = DATE_FORMAT.format(LocalDateTime.now());
            String filename = date + "-ae2.png";
            File outFile = new File(screenshotsDir, filename);
            for (int i = 1; outFile.exists() && i < 99; i++) {
                filename = date + "-ae2-" + i + ".png";
                outFile = new File(screenshotsDir, filename);
            }
            outImg.writeToFile(outFile);

            String absPath = outFile.getAbsolutePath();
            Component link = Component.literal(filename)
                    .withStyle(ChatFormatting.UNDERLINE)
                    .withStyle(s -> s.withClickEvent(
                            new ClickEvent(ClickEvent.Action.OPEN_FILE, absPath)));
            sendChat(mc, Component.translatable("screenshot.success", link));
        } catch (Exception e) {
            AELog.warn(e, "Failed to export crafting tree screenshot");
            sendChat(mc, Component.translatable("screenshot.failure", String.valueOf(e.getMessage())));
        } finally {
            if (fb != null) {
                fb.destroyBuffers();
            }
            mc.getMainRenderTarget().bindWrite(true);
        }
    }

    private static void sendChat(Minecraft mc, Component message) {
        if (mc.player != null) {
            mc.player.displayClientMessage(message, false);
        } else if (mc.gui != null) {
            mc.gui.getChat().addMessage(message);
        }
    }
}

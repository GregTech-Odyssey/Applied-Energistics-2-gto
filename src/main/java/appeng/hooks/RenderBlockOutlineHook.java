package appeng.hooks;

import static net.minecraft.client.renderer.RenderStateShard.COLOR_WRITE;
import static net.minecraft.client.renderer.RenderStateShard.ITEM_ENTITY_TARGET;
import static net.minecraft.client.renderer.RenderStateShard.NO_CULL;
import static net.minecraft.client.renderer.RenderStateShard.RENDERTYPE_LINES_SHADER;
import static net.minecraft.client.renderer.RenderStateShard.TRANSLUCENT_TRANSPARENCY;
import static net.minecraft.client.renderer.RenderStateShard.VIEW_OFFSET_Z_LAYERING;

import java.util.OptionalDouble;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;

import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraftforge.client.event.RenderHighlightEvent;
import net.minecraftforge.common.MinecraftForge;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import appeng.api.implementations.items.IFacadeItem;
import appeng.api.parts.IFacadePart;
import appeng.api.parts.IPart;
import appeng.api.parts.IPartHost;
import appeng.api.parts.IPartItem;
import appeng.core.AEConfig;
import appeng.core.definitions.AEParts;
import appeng.items.parts.FacadeItem;
import appeng.parts.BusCollisionHelper;
import appeng.parts.PartPlacement;

public class RenderBlockOutlineHook {
    private RenderBlockOutlineHook() {
    }

    /**
     * Similar to {@link RenderType#LINES}, but with inverted depth test.
     */
    public static final RenderType LINES_BEHIND_BLOCK = RenderType.create(
            "lines_behind_block",
            DefaultVertexFormat.POSITION_COLOR_NORMAL,
            VertexFormat.Mode.LINES,
            256,
            false,
            false,
            RenderType.CompositeState.builder()
                    .setShaderState(RENDERTYPE_LINES_SHADER)
                    .setLineState(new RenderStateShard.LineStateShard(OptionalDouble.empty()))
                    .setLayeringState(VIEW_OFFSET_Z_LAYERING)
                    .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                    .setDepthTestState(new RenderStateShard.DepthTestStateShard(">", GL11.GL_GREATER))
                    .setOutputState(ITEM_ENTITY_TARGET)
                    .setWriteMaskState(COLOR_WRITE)
                    .setCullState(NO_CULL)
                    .createCompositeState(false));

    public static void install() {
        MinecraftForge.EVENT_BUS.addListener(RenderBlockOutlineHook::handleEvent);
    }

    private static void handleEvent(RenderHighlightEvent.Block evt) {
        var level = Minecraft.getInstance().level;
        var poseStack = evt.getPoseStack();
        var buffers = evt.getMultiBufferSource();
        var camera = evt.getCamera();
        if (level == null || buffers == null) {
            return;
        }

        var blockHitResult = evt.getTarget();
        if (blockHitResult.getType() != HitResult.Type.BLOCK) {
            return;
        }

        if (replaceBlockOutline(level, poseStack, buffers, camera, blockHitResult)) {
            evt.setCanceled(true);
        }
    }

    /*
     * Changes block outline rendering such that it renders only for individual parts, not for the entire part host.
     */
    private static boolean replaceBlockOutline(ClientLevel level,
            PoseStack poseStack,
            MultiBufferSource buffers,
            Camera camera,
            BlockHitResult hitResult) {

        var player = Minecraft.getInstance().player;
        if (player == null) {
            return false;
        }

        var preview = AEConfig.instance().isPlacementPreviewEnabled();
        var itemInHand = preview ? player.getItemInHand(InteractionHand.MAIN_HAND) : ItemStack.EMPTY;
        if (preview) {
            showPartPlacementPreview(player, poseStack, buffers, camera, hitResult, itemInHand);
        }

        // Hit test against all attached parts to highlight the part that is relevant
        var pos = hitResult.getBlockPos();
        if (level.getBlockEntity(pos) instanceof IPartHost partHost) {

            if (preview) {
                showFacadePlacementPreview(poseStack, buffers, camera, hitResult, partHost, itemInHand);
            }

            var selectedPart = partHost.selectPartWorld(hitResult.getLocation());
            if (selectedPart.facade != null) {
                var boxes = getFacadeBoxes(selectedPart.facade, selectedPart.side, false);
                renderBoxes(poseStack, buffers, camera, pos, boxes, false, false);
                return true;
            }
            if (selectedPart.part != null) {
                var boxes = getPartBoxes(selectedPart.part, selectedPart.side);
                renderBoxes(poseStack, buffers, camera, pos, boxes, false, false);
                return true;
            }
        }

        return false;
    }

    private static void showFacadePlacementPreview(PoseStack poseStack,
            MultiBufferSource buffers,
            Camera camera,
            BlockHitResult blockHitResult,
            IPartHost partHost,
            ItemStack itemInHand) {
        if (itemInHand.getItem() instanceof IFacadeItem facadeItem) {
            var side = blockHitResult.getDirection();
            var facade = facadeItem.createPartFromItemStack(itemInHand, side);
            if (facade != null && FacadeItem.canPlaceFacade(partHost, facade)) {
                var boxes = getFacadeBoxes(facade, side, partHost.getPart(side) == null);
                renderPreview(poseStack, buffers, camera, blockHitResult.getBlockPos(), boxes);
            }
        }
    }

    private static void showPartPlacementPreview(
            Player player,
            PoseStack poseStack,
            MultiBufferSource buffers,
            Camera camera,
            BlockHitResult blockHitResult,
            ItemStack itemInHand) {
        if (itemInHand.getItem() instanceof IPartItem<?> partItem) {
            var placement = PartPlacement.getPartPlacement(player,
                    player.level(),
                    itemInHand,
                    blockHitResult.getBlockPos(),
                    blockHitResult.getDirection(),
                    blockHitResult.getLocation());

            if (placement != null) {
                var boxes = getPartBoxes(partItem.createPart(), placement.side());
                renderPreview(poseStack, buffers, camera, placement.pos(), boxes);
            }
        }
    }

    private static ObjectArrayList<AABB> getPartBoxes(IPart part, Direction side) {
        var boxes = new ObjectArrayList<AABB>(2);
        part.getBoxes(new BusCollisionHelper(boxes, side, true));
        return boxes;
    }

    private static ObjectArrayList<AABB> getFacadeBoxes(IFacadePart facade, Direction side, boolean includeAnchor) {
        var boxes = new ObjectArrayList<AABB>(includeAnchor ? 2 : 1);
        var helper = new BusCollisionHelper(boxes, side, true);
        // An empty side needs an anchor under the facade in both preview passes.
        if (includeAnchor) {
            AEParts.CABLE_ANCHOR.asItem().createPart().getBoxes(helper);
        }
        facade.getBoxes(helper, false);
        return boxes;
    }

    private static void renderPreview(PoseStack poseStack, MultiBufferSource buffers, Camera camera, BlockPos pos,
            ObjectArrayList<AABB> boxes) {
        renderBoxes(poseStack, buffers, camera, pos, boxes, true, true);
        renderBoxes(poseStack, buffers, camera, pos, boxes, true, false);
    }

    private static void renderBoxes(PoseStack poseStack,
            MultiBufferSource buffers,
            Camera camera,
            BlockPos pos,
            ObjectArrayList<AABB> boxes,
            boolean preview,
            boolean insideBlock) {
        RenderType renderType = insideBlock ? LINES_BEHIND_BLOCK : RenderType.lines();
        var buffer = buffers.getBuffer(renderType);
        float alpha = insideBlock ? 0.2f : preview ? 0.6f : 0.4f;
        float color = preview ? 1 : 0;
        var last = poseStack.last();
        var pose = last.pose();
        // Transforming each positive unit axis selects one column of the normal matrix.
        var normal = last.normal();
        var cameraPos = camera.getPosition();
        double x = pos.getX() - cameraPos.x;
        double y = pos.getY() - cameraPos.y;
        double z = pos.getZ() - cameraPos.z;

        for (int i = 0; i < boxes.size(); i++) {
            var box = boxes.get(i);
            // Keep the empty-box behavior of Shapes.create without building and scanning a voxel grid.
            if (box.getXsize() < Shapes.EPSILON || box.getYsize() < Shapes.EPSILON || box.getZsize() < Shapes.EPSILON) {
                continue;
            }

            // Near a voxel boundary, let vanilla handle rounding and boxes that collapse to zero width.
            if (maySnap(box.minX) || maySnap(box.minY) || maySnap(box.minZ)
                    || maySnap(box.maxX) || maySnap(box.maxY) || maySnap(box.maxZ)) {
                LevelRenderer.renderShape(poseStack, buffer, Shapes.create(box), x, y, z, color, color, color, alpha);
                continue;
            }

            float x0 = (float) (box.minX + x);
            float y0 = (float) (box.minY + y);
            float z0 = (float) (box.minZ + z);
            float x1 = (float) (box.maxX + x);
            float y1 = (float) (box.maxY + y);
            float z1 = (float) (box.maxZ + z);

            // Match VoxelShape.forAllEdges order and direction for translucent lines at shared corners.
            edge(pose, buffer, color, alpha, x0, y0, z0, x0, y0, z1, normal.m20(), normal.m21(), normal.m22());
            edge(pose, buffer, color, alpha, x0, y1, z0, x0, y1, z1, normal.m20(), normal.m21(), normal.m22());
            edge(pose, buffer, color, alpha, x1, y0, z0, x1, y0, z1, normal.m20(), normal.m21(), normal.m22());
            edge(pose, buffer, color, alpha, x1, y1, z0, x1, y1, z1, normal.m20(), normal.m21(), normal.m22());

            edge(pose, buffer, color, alpha, x0, y0, z0, x0, y1, z0, normal.m10(), normal.m11(), normal.m12());
            edge(pose, buffer, color, alpha, x1, y0, z0, x1, y1, z0, normal.m10(), normal.m11(), normal.m12());
            edge(pose, buffer, color, alpha, x0, y0, z1, x0, y1, z1, normal.m10(), normal.m11(), normal.m12());
            edge(pose, buffer, color, alpha, x1, y0, z1, x1, y1, z1, normal.m10(), normal.m11(), normal.m12());

            edge(pose, buffer, color, alpha, x0, y0, z0, x1, y0, z0, normal.m00(), normal.m01(), normal.m02());
            edge(pose, buffer, color, alpha, x0, y0, z1, x1, y0, z1, normal.m00(), normal.m01(), normal.m02());
            edge(pose, buffer, color, alpha, x0, y1, z0, x1, y1, z0, normal.m00(), normal.m01(), normal.m02());
            edge(pose, buffer, color, alpha, x0, y1, z1, x1, y1, z1, normal.m00(), normal.m01(), normal.m02());
        }
    }

    private static boolean maySnap(double coordinate) {
        // Shapes.findBits only rounds to grids up to 8 cells per axis. Exact coordinates need no rounding.
        double scaled = coordinate * 8;
        double nearest = Math.rint(scaled);
        return scaled != nearest && Math.abs(scaled - nearest) < Shapes.EPSILON * 8;
    }

    private static void edge(Matrix4f pose, VertexConsumer buffer, float color, float alpha,
            float x0, float y0, float z0, float x1, float y1, float z1, float nx, float ny, float nz) {
        buffer.vertex(pose, x0, y0, z0).color(color, color, color, alpha).normal(nx, ny, nz)
                .endVertex();
        buffer.vertex(pose, x1, y1, z1).color(color, color, color, alpha).normal(nx, ny, nz)
                .endVertex();
    }
}

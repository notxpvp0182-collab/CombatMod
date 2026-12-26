package com.combatmod.gui;

import com.combatmod.CombatModClient;
import com.combatmod.module.combat.AimAssistModule;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;

import java.util.Locale;

public class HudOverlayRenderer {
    private static final Identifier TARGET_HUD_ID = Identifier.of("combat", "target_hud");
    public static final int BOX_WIDTH = 154;
    public static final int BOX_HEIGHT = 38;

    public static void register() {
        HudElementRegistry.addLast(TARGET_HUD_ID, HudOverlayRenderer::render);
    }

    public static int getRenderX(MinecraftClient client, AimAssistModule aimAssist, int sw) {
        double pctX = aimAssist.hudPosX.getValue() / 100.0;
        int x = (int) (sw * pctX);
        return MathHelper.clamp(x, 4, Math.max(4, sw - BOX_WIDTH - 4));
    }

    public static int getRenderY(MinecraftClient client, AimAssistModule aimAssist, int sh) {
        double pctY = aimAssist.hudPosY.getValue() / 100.0;
        int y = (int) (sh * pctY);
        return MathHelper.clamp(y, 4, Math.max(4, sh - BOX_HEIGHT - 4));
    }

    private static long lastFrameNanos = 0L;
    private static float shownHealthPct = 1.0f;

    private static void render(DrawContext context, RenderTickCounter tickCounter) {
        MinecraftClient client = MinecraftClient.getInstance();

        long now = System.nanoTime();
        float dt = lastFrameNanos == 0L ? 0.016f : Math.min(0.1f, (now - lastFrameNanos) / 1.0e9f);
        lastFrameNanos = now;

        if (client.player == null || client.world == null) {
            return;
        }

        AimAssistModule aimAssist = CombatModClient.getInstance().getModuleManager().getModule(AimAssistModule.class);
        if (aimAssist == null) {
            return;
        }

        // per-frame smooth aiming (works even when the HUD is hidden with F1)
        aimAssist.onFrame(client, dt);

        if (client.options.hudHidden || !aimAssist.isEnabled() || !aimAssist.showIndicator.getValue()) {
            return;
        }

        LivingEntity target = aimAssist.getCurrentTarget();
        boolean isGuiEditing = client.currentScreen instanceof CombatClickGuiScreen;
        if (target == null && !isGuiEditing) {
            return;
        }

        TextRenderer tr = client.textRenderer;
        int sw = context.getScaledWindowWidth();
        int sh = context.getScaledWindowHeight();
        int x = getRenderX(client, aimAssist, sw);
        int y = getRenderY(client, aimAssist, sh);

        boolean locked = aimAssist.isTargetManuallyLocked();
        int accent = locked ? 0xFFEF4466 : 0xFF8B5CF6;
        int accent2 = locked ? 0xFFFF8FA3 : 0xFF22D3EE;

        UiDraw.shadow(context, x, y, BOX_WIDTH, BOX_HEIGHT, 8, 5, 0.5f);
        UiDraw.rr(context, x - 1, y - 1, BOX_WIDTH + 2, BOX_HEIGHT + 2, 9, 0xFF2A2D3E);
        UiDraw.rr(context, x, y, BOX_WIDTH, BOX_HEIGHT, 8, 0xF00E0F16);
        UiDraw.gradH(context, x + 8, y + 1, BOX_WIDTH - 16, 1, accent, accent2);

        String name = target != null ? target.getName().getString() : "Preview";
        String title = isGuiEditing && target == null ? "Drag me" : (locked ? "LOCKED  " : "") + name;
        context.drawTextWithShadow(tr, tr.trimToWidth(title, BOX_WIDTH - 12), x + 7, y + 6, 0xFFF1F3FA);

        float health = target != null ? Math.max(0.0f, target.getHealth() + target.getAbsorptionAmount()) : 20.0f;
        float maxHealth = target != null ? Math.max(1.0f, target.getMaxHealth() + target.getAbsorptionAmount()) : 20.0f;
        float healthPct = MathHelper.clamp(health / maxHealth, 0.0f, 1.0f);
        shownHealthPct += (healthPct - shownHealthPct) * (1.0f - (float) Math.exp(-dt * 10.0f));
        double dist = target != null ? Math.sqrt(client.player.squaredDistanceTo(target)) : 3.5;

        String info = String.format(Locale.ROOT, "%.1f HP   %.1fm", health, dist);
        context.drawTextWithShadow(tr, info, x + 7, y + 17, 0xFF8D93AD);

        int barX = x + 7;
        int barY = y + 29;
        int barW = BOX_WIDTH - 14;
        UiDraw.rr(context, barX, barY, barW, 4, 2, 0xFF1A1C2B);
        int fillW = Math.max(4, (int) (barW * shownHealthPct));
        int barColor = shownHealthPct > 0.5f ? 0xFF34D399 : (shownHealthPct > 0.25f ? 0xFFFBBF24 : 0xFFEF4466);
        UiDraw.rr(context, barX, barY, fillW, 4, 2, barColor);
    }
}

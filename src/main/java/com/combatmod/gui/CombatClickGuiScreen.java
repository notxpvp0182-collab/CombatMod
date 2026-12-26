package com.combatmod.gui;

import com.combatmod.CombatModClient;
import com.combatmod.config.BooleanSetting;
import com.combatmod.config.DoubleSetting;
import com.combatmod.config.EnumSetting;
import com.combatmod.config.KeybindSetting;
import com.combatmod.config.Setting;
import com.combatmod.module.Category;
import com.combatmod.module.Module;
import com.combatmod.module.combat.AimAssistModule;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** Premium rounded Click GUI: animated switches, glowing sliders, soft shadow, footer tooltips. */
public class CombatClickGuiScreen extends Screen {
    // ---- palette ----
    private static final int COL_DIM = 0x88050609;
    private static final int COL_BORDER = 0xFF2A2D3E;
    private static final int COL_BG = 0xF50E0F16;
    private static final int COL_HEADER = 0xFF141623;
    private static final int COL_PANEL = 0xFF121320;
    private static final int COL_CARD = 0xFF1A1C2B;
    private static final int COL_CARD_HOVER = 0xFF23263A;
    private static final int COL_CHIP = 0xFF0E0F18;
    private static final int COL_ACCENT = 0xFF8B5CF6;
    private static final int COL_ACCENT_2 = 0xFF22D3EE;
    private static final int COL_DANGER = 0xFFEF4466;
    private static final int COL_OFF = 0xFF3A3E55;
    private static final int COL_TEXT = 0xFFF1F3FA;
    private static final int COL_MUTED = 0xFF8D93AD;

    // ---- layout ----
    private static final int HEADER_H = 34;
    private static final int FOOTER_H = 16;
    private static final int SIDEBAR_W = 100;
    private static final int MOD_H = 34;
    private static final int MOD_STEP = 40;
    private static final int SETTINGS_LIST_W = 170;
    private static final int SEARCH_W = 150;
    private static final int GUI_KEY_W = 96;
    private static final int RESET_W = 66;

    private Category selectedCategory = Category.COMBAT;
    private Module selectedModuleForSettings = null;
    private String searchQuery = "";
    private boolean searchFocused = false;

    private DoubleSetting draggingSlider = null;
    private int draggingSliderX = 0;
    private int draggingSliderWidth = 1;

    private boolean isDraggingHud = false;
    private int hudDragOffsetX = 0;
    private int hudDragOffsetY = 0;

    private KeybindSetting listeningKeybind = null;
    private boolean listeningForGuiKey = false;

    private double settingsScrollOffset = 0.0;
    private double settingsScrollTarget = 0.0;
    private int maxSettingsScroll = 0;

    private float openProgress = 0.0f;
    private float alphaMul = 1.0f;
    private long lastNanos = 0L;
    private String footerText = "";

    private final Map<Object, Float> hoverAnim = new IdentityHashMap<>();
    private final Map<Object, Float> toggleAnim = new IdentityHashMap<>();
    private final Map<Object, Float> sliderAnim = new IdentityHashMap<>();

    public CombatClickGuiScreen() {
        super(Text.literal("Combat Click GUI"));
    }

    @Override
    protected void init() {
        super.init();
        openProgress = 0.0f;
        lastNanos = 0L;
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void removed() {
        super.removed();
        draggingSlider = null;
        isDraggingHud = false;
        listeningKeybind = null;
        listeningForGuiKey = false;
        CombatModClient.getInstance().getConfigManager().save();
    }

    // ---------------------------------------------------------------- geometry

    private int getWindowWidth() {
        return Math.min(540, this.width - 24);
    }

    private int getWindowHeight() {
        return Math.min(340, this.height - 24);
    }

    private int getWindowX() {
        return (this.width - getWindowWidth()) / 2;
    }

    private int getWindowY() {
        return (this.height - getWindowHeight()) / 2;
    }

    private int modListWidth(int winW) {
        return selectedModuleForSettings == null ? (winW - SIDEBAR_W - 18) : SETTINGS_LIST_W;
    }

    private int rowHeight(Setting<?> s) {
        return (s instanceof DoubleSetting) ? 34 : 26;
    }

    private List<Module> getFilteredModules() {
        String q = searchQuery.trim().toLowerCase(Locale.ROOT);
        return CombatModClient.getInstance().getModuleManager().getModulesByCategory(selectedCategory)
                .stream()
                .filter(m -> q.isEmpty()
                        || m.getName().toLowerCase(Locale.ROOT).contains(q)
                        || m.getDescription().toLowerCase(Locale.ROOT).contains(q))
                .collect(Collectors.toList());
    }

    // ---------------------------------------------------------------- animation helpers

    private float anim(Map<Object, Float> map, Object key, float target, float dt, float speed) {
        float cur = map.getOrDefault(key, target);
        cur += (target - cur) * (1.0f - (float) Math.exp(-dt * speed));
        if (Math.abs(target - cur) < 0.002f) {
            cur = target;
        }
        map.put(key, cur);
        return cur;
    }

    private int a(int color) {
        return UiDraw.alpha(color, alphaMul);
    }

    private void text(DrawContext ctx, String s, int x, int y, int color) {
        ctx.drawTextWithShadow(this.textRenderer, s, x, y, a(color));
    }

    private void switchPill(DrawContext ctx, int x, int y, int w, int h, float t) {
        UiDraw.rr(ctx, x, y, w, h, h / 2, a(UiDraw.lerp(COL_OFF, COL_ACCENT, t)));
        int knob = h - 4;
        int kx = x + 2 + (int) ((w - knob - 4) * t);
        UiDraw.rr(ctx, kx, y + 2, knob, knob, knob / 2, a(UiDraw.lerp(0xFFB4B9CF, 0xFFFFFFFF, t)));
    }

    // ---------------------------------------------------------------- render

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        long now = System.nanoTime();
        float dt = lastNanos == 0L ? 0.016f : Math.min(0.1f, (now - lastNanos) / 1.0e9f);
        lastNanos = now;

        openProgress = Math.min(1.0f, openProgress + dt * 5.0f);
        float ease = 1.0f - (float) Math.pow(1.0f - openProgress, 3.0);
        alphaMul = Math.max(0.05f, ease);

        settingsScrollOffset += (settingsScrollTarget - settingsScrollOffset) * (1.0f - (float) Math.exp(-dt * 18.0f));

        footerText = "Left-click: toggle   |   Right-click: settings";

        int winW = getWindowWidth();
        int fullH = getWindowHeight();
        int winH = (int) (fullH * (0.92f + 0.08f * ease));
        int winX = getWindowX();
        int winY = (this.height - winH) / 2;

        context.fill(0, 0, this.width, this.height, a(COL_DIM));

        // shadow + frame
        UiDraw.shadow(context, winX, winY, winW, winH, 10, 8, 0.55f * alphaMul);
        UiDraw.rr(context, winX - 1, winY - 1, winW + 2, winH + 2, 11, a(COL_BORDER));
        UiDraw.rr(context, winX, winY, winW, winH, 10, a(COL_BG));

        // ---- header
        UiDraw.rr(context, winX, winY, winW, HEADER_H, 10, a(COL_HEADER));
        context.fill(winX, winY + HEADER_H - 10, winX + winW, winY + HEADER_H, a(COL_HEADER));
        UiDraw.gradH(context, winX + 10, winY + HEADER_H - 1, winW - 20, 1, a(COL_ACCENT), a(COL_ACCENT_2));

        text(context, "COMBAT", winX + 12, winY + 13, COL_ACCENT_2);
        text(context, "CLIENT", winX + 12 + this.textRenderer.getWidth("COMBAT "), winY + 13, COL_TEXT);

        int searchX = winX + 112;
        int searchY = winY + 8;
        UiDraw.rrBorder(context, searchX, searchY, SEARCH_W, 18, 6, a(COL_CHIP),
                a(searchFocused ? COL_ACCENT : COL_BORDER));
        String displaySearch = searchQuery.isEmpty() && !searchFocused
                ? "Search modules..."
                : searchQuery + (searchFocused && (System.currentTimeMillis() / 500) % 2 == 0 ? "_" : "");
        text(context, displaySearch, searchX + 7, searchY + 5,
                searchQuery.isEmpty() && !searchFocused ? COL_MUTED : COL_TEXT);

        int guiKeyBtnX = winX + winW - GUI_KEY_W - RESET_W - 16;
        int guiKeyBtnY = winY + 8;
        float gkHover = anim(hoverAnim, "guikey", isHovered(mouseX, mouseY, guiKeyBtnX, guiKeyBtnY, GUI_KEY_W, 18) ? 1 : 0, dt, 18);
        UiDraw.rr(context, guiKeyBtnX, guiKeyBtnY, GUI_KEY_W, 18, 6, a(UiDraw.lerp(COL_CARD, COL_CARD_HOVER, gkHover)));
        String guiKeyLabel = listeningForGuiKey
                ? "GUI Key: [...]"
                : "GUI: " + formatKey(CombatModClient.getInstance().getConfigManager().getGuiToggleKey());
        text(context, guiKeyLabel, guiKeyBtnX + 7, guiKeyBtnY + 5, listeningForGuiKey ? COL_ACCENT_2 : COL_MUTED);

        int resetBtnX = winX + winW - RESET_W - 8;
        int resetBtnY = winY + 8;
        float rsHover = anim(hoverAnim, "reset", isHovered(mouseX, mouseY, resetBtnX, resetBtnY, RESET_W, 18) ? 1 : 0, dt, 18);
        UiDraw.rr(context, resetBtnX, resetBtnY, RESET_W, 18, 6, a(UiDraw.lerp(COL_CARD, COL_DANGER, rsHover)));
        text(context, "Reset All", resetBtnX + (RESET_W - this.textRenderer.getWidth("Reset All")) / 2, resetBtnY + 5, COL_TEXT);

        // ---- sidebar
        int contentTop = winY + HEADER_H + 1;
        int contentBottom = winY + winH - FOOTER_H;
        context.fill(winX + SIDEBAR_W, contentTop + 8, winX + SIDEBAR_W + 1, contentBottom - 8, a(COL_BORDER));

        int catY = contentTop + 10;
        for (Category category : Category.values()) {
            boolean active = category == selectedCategory;
            boolean hov = isHovered(mouseX, mouseY, winX + 8, catY, SIDEBAR_W - 16, 24);
            float h = anim(hoverAnim, category, (active || hov) ? 1 : 0, dt, 16);
            UiDraw.rr(context, winX + 8, catY, SIDEBAR_W - 16, 24, 7,
                    a(UiDraw.lerp(0x00000000, active ? 0xFF262A44 : COL_CARD, h)));
            if (active) {
                UiDraw.rr(context, winX + 8, catY + 5, 3, 14, 2, a(COL_ACCENT));
            }
            text(context, category.getDisplayName(), winX + 18, catY + 8, active ? COL_TEXT : COL_MUTED);
            catY += 28;
        }
        text(context, "v1.1", winX + 14, contentBottom - 14, 0xFF4B5068);

        // ---- module cards
        int modListX = winX + SIDEBAR_W + 10;
        int modListW = modListWidth(winW);
        int modY = contentTop + 8;

        for (Module module : getFilteredModules()) {
            boolean hovered = isHovered(mouseX, mouseY, modListX, modY, modListW, MOD_H);
            boolean settingsOpen = module == selectedModuleForSettings;
            float h = anim(hoverAnim, module, (hovered || settingsOpen) ? 1 : 0, dt, 16);
            float on = anim(toggleAnim, module, module.isEnabled() ? 1 : 0, dt, 14);

            if (settingsOpen) {
                UiDraw.rr(context, modListX - 1, modY - 1, modListW + 2, MOD_H + 2, 8, a(COL_ACCENT));
            }
            UiDraw.rr(context, modListX, modY, modListW, MOD_H, 7, a(UiDraw.lerp(COL_CARD, COL_CARD_HOVER, h)));

            text(context, module.getName(), modListX + 10, modY + 7, UiDraw.lerp(COL_TEXT, 0xFFFFFFFF, on));
            int descMax = modListW - 20 - 36;
            String desc = this.textRenderer.trimToWidth(module.getDescription(), descMax);
            text(context, desc, modListX + 10, modY + 19, COL_MUTED);

            switchPill(context, modListX + modListW - 34, modY + (MOD_H - 14) / 2, 26, 14, on);

            if (hovered) {
                footerText = module.getDescription();
            }
            modY += MOD_STEP;
        }

        // ---- settings panel
        if (selectedModuleForSettings != null) {
            int panelX = modListX + modListW + 8;
            int panelW = (winX + winW) - panelX - 8;
            int panelTop = contentTop + 8;
            int panelBottom = contentBottom - 8;

            UiDraw.rr(context, panelX, panelTop, panelW, panelBottom - panelTop, 8, a(COL_PANEL));
            UiDraw.rr(context, panelX, panelTop, panelW, 24, 8, a(COL_CARD));
            context.fill(panelX, panelTop + 12, panelX + panelW, panelTop + 24, a(COL_CARD));
            text(context, selectedModuleForSettings.getName() + " Settings", panelX + 10, panelTop + 8, COL_TEXT);

            int modResetW = 44;
            int modResetX = panelX + panelW - modResetW - 5;
            int modResetY = panelTop + 4;
            float mr = anim(hoverAnim, "modreset", isHovered(mouseX, mouseY, modResetX, modResetY, modResetW, 16) ? 1 : 0, dt, 18);
            UiDraw.rr(context, modResetX, modResetY, modResetW, 16, 5, a(UiDraw.lerp(COL_CHIP, COL_DANGER, mr)));
            text(context, "Reset", modResetX + (modResetW - this.textRenderer.getWidth("Reset")) / 2, modResetY + 4, COL_TEXT);

            int scissorTop = panelTop + 28;
            int scissorBottom = panelBottom - 4;
            context.enableScissor(panelX, scissorTop, panelX + panelW, scissorBottom);

            int settingY = scissorTop + 2 - (int) settingsScrollOffset;
            int contentHeight = 0;
            int ctrlX = panelX + 8;
            int ctrlW = panelW - 20;

            for (Setting<?> setting : selectedModuleForSettings.getSettings()) {
                int rowH = rowHeight(setting);
                renderSettingControl(context, setting, ctrlX, settingY, ctrlW, rowH, mouseX, mouseY, dt,
                        scissorTop, scissorBottom);
                settingY += rowH + 5;
                contentHeight += rowH + 5;
            }

            int visibleHeight = scissorBottom - scissorTop;
            maxSettingsScroll = Math.max(0, contentHeight - visibleHeight + 6);
            settingsScrollTarget = MathHelper.clamp(settingsScrollTarget, 0.0, maxSettingsScroll);
            settingsScrollOffset = MathHelper.clamp(settingsScrollOffset, 0.0, maxSettingsScroll);

            context.disableScissor();

            if (maxSettingsScroll > 0) {
                int trackH = scissorBottom - scissorTop;
                int thumbH = Math.max(18, (int) ((double) visibleHeight / (contentHeight + 6) * trackH));
                int thumbY = scissorTop + (int) ((settingsScrollOffset / maxSettingsScroll) * (trackH - thumbH));
                UiDraw.rr(context, panelX + panelW - 6, scissorTop, 3, trackH, 1, a(0xFF1A1C2B));
                UiDraw.rr(context, panelX + panelW - 6, thumbY, 3, thumbH, 1, a(COL_ACCENT));
            }
        }

        // ---- footer
        context.fill(winX + 10, contentBottom, winX + winW - 10, contentBottom + 1, a(COL_BORDER));
        String footer = this.textRenderer.trimToWidth(footerText, winW - 24);
        text(context, footer, winX + 12, contentBottom + 5, COL_MUTED);
    }

    private void renderSettingControl(DrawContext context, Setting<?> setting, int x, int y, int width, int rowH,
                                      int mouseX, int mouseY, float dt, int clipTop, int clipBottom) {
        boolean visible = y + rowH >= clipTop && y <= clipBottom;
        boolean hovered = visible && isHovered(mouseX, mouseY, x, y, width, rowH)
                && mouseY >= clipTop && mouseY <= clipBottom;
        float h = anim(hoverAnim, setting, hovered ? 1 : 0, dt, 16);
        int bg = a(UiDraw.lerp(COL_CARD, COL_CARD_HOVER, h));
        if (hovered) {
            footerText = setting.getName() + " - " + setting.getDescription();
        }

        if (setting instanceof BooleanSetting boolSetting) {
            UiDraw.rr(context, x, y, width, rowH, 6, bg);
            text(context, boolSetting.getName(), x + 8, y + 9, COL_TEXT);
            float t = anim(toggleAnim, setting, boolSetting.getValue() ? 1 : 0, dt, 14);
            switchPill(context, x + width - 32, y + (rowH - 14) / 2, 26, 14, t);
            return;
        }

        if (setting instanceof DoubleSetting ds) {
            UiDraw.rr(context, x, y, width, rowH, 6, bg);
            text(context, ds.getName(), x + 8, y + 6, COL_TEXT);
            String val = String.format(Locale.ROOT, "%.2f", ds.getValue());
            if (ds.getStep() >= 0.1 - 1e-9) {
                val = String.format(Locale.ROOT, "%.1f", ds.getValue());
            }
            text(context, val, x + width - 8 - this.textRenderer.getWidth(val), y + 6, COL_ACCENT_2);

            int barX = x + 8;
            int barY = y + 23;
            int barW = width - 16;
            double range = ds.getMax() - ds.getMin();
            float pct = (float) MathHelper.clamp((ds.getValue() - ds.getMin()) / (range <= 0 ? 1 : range), 0.0, 1.0);
            float shown = anim(sliderAnim, setting, pct, dt, 22);

            UiDraw.rr(context, barX, barY, barW, 4, 2, a(COL_CHIP));
            int fillW = Math.max(4, (int) (barW * shown));
            UiDraw.rr(context, barX, barY, fillW, 4, 2, a(COL_ACCENT));
            UiDraw.gradH(context, barX + 2, barY, Math.max(1, fillW - 4), 4, a(COL_ACCENT), a(COL_ACCENT_2));
            int kx = barX + (int) ((barW - 8) * shown);
            boolean dragging = draggingSlider == ds;
            UiDraw.rr(context, kx - 1, barY - 3, 10, 10, 5, a(UiDraw.alpha(COL_ACCENT_2, dragging ? 0.45f : 0.0f)));
            UiDraw.rr(context, kx, barY - 2, 8, 8, 4, a(0xFFFFFFFF));
            return;
        }

        if (setting instanceof EnumSetting<?> enumSetting) {
            UiDraw.rr(context, x, y, width, rowH, 6, bg);
            text(context, enumSetting.getName(), x + 8, y + 9, COL_TEXT);
            String v = enumSetting.getValue().toString();
            int vw = this.textRenderer.getWidth(v) + 14;
            UiDraw.rr(context, x + width - vw - 6, y + 4, vw, rowH - 8, 5, a(COL_CHIP));
            text(context, v, x + width - vw + 1, y + 9, COL_ACCENT_2);
            return;
        }

        if (setting instanceof KeybindSetting keybindSetting) {
            UiDraw.rr(context, x, y, width, rowH, 6, bg);
            boolean listening = (listeningKeybind == keybindSetting);
            text(context, keybindSetting.getName(), x + 8, y + 9, COL_TEXT);
            String v = listening ? "Press key..." : keybindSetting.getKeyName();
            int vw = this.textRenderer.getWidth(v) + 14;
            UiDraw.rr(context, x + width - vw - 6, y + 4, vw, rowH - 8, 5, a(listening ? COL_ACCENT : COL_CHIP));
            text(context, v, x + width - vw + 1, y + 9, listening ? COL_TEXT : COL_MUTED);
            return;
        }

        UiDraw.rr(context, x, y, width, rowH, 6, bg);
    }

    // ---------------------------------------------------------------- input

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        double mouseX = click.x();
        double mouseY = click.y();
        int button = click.button();

        AimAssistModule aimAssist = CombatModClient.getInstance().getModuleManager().getModule(AimAssistModule.class);
        if (aimAssist != null && aimAssist.showIndicator.getValue()) {
            int hudX = HudOverlayRenderer.getRenderX(this.client, aimAssist, this.width);
            int hudY = HudOverlayRenderer.getRenderY(this.client, aimAssist, this.height);
            if (isHovered(mouseX, mouseY, hudX, hudY, HudOverlayRenderer.BOX_WIDTH, HudOverlayRenderer.BOX_HEIGHT)) {
                isDraggingHud = true;
                hudDragOffsetX = (int) mouseX - hudX;
                hudDragOffsetY = (int) mouseY - hudY;
                return true;
            }
        }

        int winW = getWindowWidth();
        int winH = getWindowHeight();
        int winX = getWindowX();
        int winY = getWindowY();

        int searchX = winX + 112;
        int searchY = winY + 8;
        searchFocused = isHovered(mouseX, mouseY, searchX, searchY, SEARCH_W, 18);
        if (searchFocused && button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            searchQuery = "";
            return true;
        }

        int guiKeyBtnX = winX + winW - GUI_KEY_W - RESET_W - 16;
        int guiKeyBtnY = winY + 8;
        if (isHovered(mouseX, mouseY, guiKeyBtnX, guiKeyBtnY, GUI_KEY_W, 18) && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            listeningForGuiKey = !listeningForGuiKey;
            listeningKeybind = null;
            return true;
        }

        int resetBtnX = winX + winW - RESET_W - 8;
        int resetBtnY = winY + 8;
        if (isHovered(mouseX, mouseY, resetBtnX, resetBtnY, RESET_W, 18) && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            CombatModClient.getInstance().getConfigManager().resetAllToDefaults();
            return true;
        }

        int contentTop = winY + HEADER_H + 1;
        int contentBottom = winY + winH - FOOTER_H;

        int catY = contentTop + 10;
        for (Category category : Category.values()) {
            if (isHovered(mouseX, mouseY, winX + 8, catY, SIDEBAR_W - 16, 24) && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                selectedCategory = category;
                return true;
            }
            catY += 28;
        }

        int modListX = winX + SIDEBAR_W + 10;
        int modListW = modListWidth(winW);
        int modY = contentTop + 8;

        for (Module module : getFilteredModules()) {
            if (isHovered(mouseX, mouseY, modListX, modY, modListW, MOD_H)) {
                if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                    module.toggle();
                    CombatModClient.getInstance().getConfigManager().save();
                    return true;
                } else if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
                    if (selectedModuleForSettings == module) {
                        selectedModuleForSettings = null;
                    } else {
                        selectedModuleForSettings = module;
                        settingsScrollOffset = 0.0;
                        settingsScrollTarget = 0.0;
                    }
                    listeningKeybind = null;
                    return true;
                }
            }
            modY += MOD_STEP;
        }

        if (selectedModuleForSettings != null) {
            int panelX = modListX + modListW + 8;
            int panelW = (winX + winW) - panelX - 8;
            int panelTop = contentTop + 8;
            int panelBottom = contentBottom - 8;

            int modResetW = 44;
            int modResetX = panelX + panelW - modResetW - 5;
            int modResetY = panelTop + 4;
            if (isHovered(mouseX, mouseY, modResetX, modResetY, modResetW, 16) && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                selectedModuleForSettings.resetSettings();
                CombatModClient.getInstance().getConfigManager().save();
                return true;
            }

            int scissorTop = panelTop + 28;
            int scissorBottom = panelBottom - 4;
            if (isHovered(mouseX, mouseY, panelX, scissorTop, panelW, scissorBottom - scissorTop)) {
                int settingY = scissorTop + 2 - (int) settingsScrollOffset;
                int ctrlX = panelX + 8;
                int ctrlW = panelW - 20;

                for (Setting<?> setting : selectedModuleForSettings.getSettings()) {
                    int rowH = rowHeight(setting);
                    if (isHovered(mouseX, mouseY, ctrlX, settingY, ctrlW, rowH)) {
                        handleSettingClick(setting, button, mouseX, ctrlX, ctrlW);
                        return true;
                    }
                    settingY += rowH + 5;
                }
            }
        }

        return super.mouseClicked(click, doubled);
    }

    private void handleSettingClick(Setting<?> setting, int button, double mouseX, int ctrlX, int ctrlW) {
        if (setting instanceof BooleanSetting boolSetting && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            boolSetting.toggle();
            CombatModClient.getInstance().getConfigManager().save();
        } else if (setting instanceof DoubleSetting doubleSetting && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            draggingSlider = doubleSetting;
            draggingSliderX = ctrlX + 8;
            draggingSliderWidth = Math.max(1, ctrlW - 16);
            updateSliderFromMouse(mouseX);
        } else if (setting instanceof EnumSetting<?> enumSetting) {
            if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                enumSetting.cycleNext();
            } else if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
                enumSetting.cyclePrevious();
            }
            CombatModClient.getInstance().getConfigManager().save();
        } else if (setting instanceof KeybindSetting keybindSetting) {
            if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                listeningKeybind = (listeningKeybind == keybindSetting) ? null : keybindSetting;
                listeningForGuiKey = false;
            } else if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
                keybindSetting.unbind();
                if (listeningKeybind == keybindSetting) {
                    listeningKeybind = null;
                }
                CombatModClient.getInstance().getConfigManager().save();
            }
        }
    }

    @Override
    public boolean mouseDragged(Click click, double offsetX, double offsetY) {
        if (isDraggingHud) {
            AimAssistModule aimAssist = CombatModClient.getInstance().getModuleManager().getModule(AimAssistModule.class);
            if (aimAssist != null && this.width > 0 && this.height > 0) {
                double targetX = click.x() - hudDragOffsetX;
                double targetY = click.y() - hudDragOffsetY;
                double pctX = MathHelper.clamp((targetX / this.width) * 100.0, 0.0, 100.0);
                double pctY = MathHelper.clamp((targetY / this.height) * 100.0, 0.0, 100.0);
                aimAssist.hudPosX.setValue(pctX);
                aimAssist.hudPosY.setValue(pctY);
                return true;
            }
        }
        if (draggingSlider != null && click.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            updateSliderFromMouse(click.x());
            return true;
        }
        return super.mouseDragged(click, offsetX, offsetY);
    }

    @Override
    public boolean mouseReleased(Click click) {
        if (isDraggingHud) {
            isDraggingHud = false;
            CombatModClient.getInstance().getConfigManager().save();
            return true;
        }
        if (draggingSlider != null) {
            draggingSlider = null;
            CombatModClient.getInstance().getConfigManager().save();
            return true;
        }
        return super.mouseReleased(click);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (selectedModuleForSettings != null && maxSettingsScroll > 0) {
            settingsScrollTarget = MathHelper.clamp(settingsScrollTarget - verticalAmount * 24.0, 0.0, maxSettingsScroll);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    private void updateSliderFromMouse(double mouseX) {
        if (draggingSlider == null) {
            return;
        }
        double pct = MathHelper.clamp((mouseX - draggingSliderX) / (double) draggingSliderWidth, 0.0, 1.0);
        double newVal = draggingSlider.getMin() + pct * (draggingSlider.getMax() - draggingSlider.getMin());
        draggingSlider.setValue(newVal);
    }

    @Override
    public boolean keyPressed(KeyInput input) {
        int keyCode = input.key();

        if (listeningForGuiKey) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE || keyCode == GLFW.GLFW_KEY_DELETE || keyCode == GLFW.GLFW_KEY_BACKSPACE) {
                CombatModClient.getInstance().getConfigManager().setGuiToggleKey(GLFW.GLFW_KEY_RIGHT_SHIFT);
            } else {
                CombatModClient.getInstance().getConfigManager().setGuiToggleKey(keyCode);
            }
            listeningForGuiKey = false;
            CombatModClient.getInstance().getConfigManager().save();
            return true;
        }

        if (listeningKeybind != null) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE || keyCode == GLFW.GLFW_KEY_DELETE || keyCode == GLFW.GLFW_KEY_BACKSPACE) {
                listeningKeybind.unbind();
            } else {
                listeningKeybind.setValue(keyCode);
            }
            listeningKeybind = null;
            CombatModClient.getInstance().getConfigManager().save();
            return true;
        }

        if (searchFocused) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE || keyCode == GLFW.GLFW_KEY_ENTER) {
                searchFocused = false;
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_BACKSPACE && !searchQuery.isEmpty()) {
                searchQuery = searchQuery.substring(0, searchQuery.length() - 1);
                return true;
            }
            return true;
        }

        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (selectedModuleForSettings != null) {
                selectedModuleForSettings = null;
                return true;
            }
            this.close();
            return true;
        }

        return super.keyPressed(input);
    }

    @Override
    public boolean charTyped(CharInput input) {
        if (searchFocused) {
            String str = input.asString();
            if (str != null && !str.isEmpty() && searchQuery.length() < 24) {
                char c = str.charAt(0);
                if (Character.isLetterOrDigit(c) || c == ' ' || c == '_' || c == '-') {
                    searchQuery += c;
                    return true;
                }
            }
        }
        return super.charTyped(input);
    }

    private boolean isHovered(double mouseX, double mouseY, int x, int y, int width, int height) {
        return mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + height;
    }

    private String formatKey(int keyCode) {
        if (keyCode <= 0 || keyCode == GLFW.GLFW_KEY_UNKNOWN) {
            return "NONE";
        }
        try {
            InputUtil.Key key = InputUtil.Type.KEYSYM.createFromCode(keyCode);
            String txt = key.getLocalizedText().getString();
            return (txt == null || txt.isBlank()) ? "KEY_" + keyCode : txt.toUpperCase(Locale.ROOT);
        } catch (Exception e) {
            return "KEY_" + keyCode;
        }
    }
}

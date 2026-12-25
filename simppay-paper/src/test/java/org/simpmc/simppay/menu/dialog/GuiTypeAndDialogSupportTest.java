package org.simpmc.simppay.menu.dialog;

import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;
import org.simpmc.simppay.data.GuiType;
import org.simpmc.simppay.menu.dialog.PaperDialogSupport.DialogButtonSpec;
import org.simpmc.simppay.menu.dialog.PaperDialogSupport.ResolvedGuiMode;
import org.simpmc.simppay.menu.dialog.PaperDialogSupport.TextInputSpec;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GuiTypeAndDialogSupportTest {

    @Test
    void resolvesGuiModeAccuratelyAcrossAllClientTypesAndConfigModes() {
        // AUTO mode: Bedrock -> FORM, Java 1.21.6+/26.x -> DIALOG, older Java -> MENU
        assertEquals(ResolvedGuiMode.BEDROCK_FORM, PaperDialogSupport.resolveGuiMode(GuiType.AUTO, true, false, true));
        assertEquals(ResolvedGuiMode.BEDROCK_FORM, PaperDialogSupport.resolveGuiMode(GuiType.AUTO, true, true, true));
        assertEquals(ResolvedGuiMode.DIALOG, PaperDialogSupport.resolveGuiMode(GuiType.AUTO, false, true, true));
        assertEquals(ResolvedGuiMode.MENU, PaperDialogSupport.resolveGuiMode(GuiType.AUTO, false, false, true));

        // DIALOG mode: falls back cleanly to MENU on older Java clients/servers
        assertEquals(ResolvedGuiMode.DIALOG, PaperDialogSupport.resolveGuiMode(GuiType.DIALOG, false, true, true));
        assertEquals(ResolvedGuiMode.MENU, PaperDialogSupport.resolveGuiMode(GuiType.DIALOG, false, false, true));

        // MENU mode: always Chest Menu for Java
        assertEquals(ResolvedGuiMode.MENU, PaperDialogSupport.resolveGuiMode(GuiType.MENU, false, true, true));
        assertEquals(ResolvedGuiMode.MENU, PaperDialogSupport.resolveGuiMode(GuiType.MENU, false, false, true));

        // CHAT mode: returns CHAT only when chat fallback is allowed (e.g. /bank with no args), MENU otherwise
        assertEquals(ResolvedGuiMode.CHAT, PaperDialogSupport.resolveGuiMode(GuiType.CHAT, false, true, true));
        assertEquals(ResolvedGuiMode.MENU, PaperDialogSupport.resolveGuiMode(GuiType.CHAT, false, true, false));

        // Null config defaults to AUTO
        assertEquals(ResolvedGuiMode.DIALOG, PaperDialogSupport.resolveGuiMode(null, false, true, true));
        assertEquals(ResolvedGuiMode.MENU, PaperDialogSupport.resolveGuiMode(null, false, false, true));
    }

    @Test
    void degradesGracefullyWhenPaperDialogApiIsAbsentOnPaper1214() {
        // Paper 1.21.4 test classpath does not have Paper 1.21.7+ Dialog API: must never throw NoClassDefFoundError
        assertFalse(PaperDialogSupport.isServerDialogApiAvailable());
        assertFalse(PaperDialogSupport.showMultiAction(
                null,
                Component.text("Test"),
                List.of(Component.text("Body")),
                List.of(DialogButtonSpec.closeButton(Component.text("OK"), 100)),
                null,
                2
        ));
        assertFalse(PaperDialogSupport.showConfirmationWithInputs(
                null,
                Component.text("Test"),
                List.of(),
                List.of(new TextInputSpec("amount", Component.text("Amount"), "10000", 200, 12)),
                DialogButtonSpec.closeButton(Component.text("Yes"), 100),
                DialogButtonSpec.closeButton(Component.text("No"), 100)
        ));
        assertFalse(PaperDialogSupport.showNotice(
                null,
                Component.text("Notice"),
                List.of(Component.text("Line")),
                DialogButtonSpec.closeButton(Component.text("Close"), 100)
        ));
    }
}

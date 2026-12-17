package org.noear.solon.codecli.api.web;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Contract for keeping the Settings overlay and the Other management surface exclusive. */
public class PanelNavigationWebContractTest {
    @Test
    void otherSurfaceRemembersLastSelectedTab() throws IOException {
        String other = resourceText("/static/js/management/management-hub.js");
        String uiState = resourceText("/static/js/ui-state.js");

        assertTrue(other.contains("UiState.get('other-active-tab', 'agents')"),
                "Opening Other must restore its previously selected tab");
        assertTrue(other.contains("UiState.set('other-active-tab', tab)"),
                "Selecting a tab must persist it");
        assertTrue(other.contains("nav.addEventListener('click', function () { open(); })"),
                "The Other navigation button must reopen the remembered tab");
        assertTrue(uiState.contains("other-active-tab"),
                "Other tab key must be managed by the server-backed UI state facade");
    }

    @Test
    void switchingSurfaces_restoresSettingsContentAndClosesSettingsOverlay() throws IOException {
        String settings = resourceText("/static/js/settings/settings-panel.js");
        String other = resourceText("/static/js/management/management-hub.js");

        assertTrue(settings.contains("if (typeof window.closeOtherView === 'function') window.closeOtherView();"),
                "Opening Settings must close Other so moved content is restored before displaying the overlay");
        assertTrue(settings.contains("window.closeSettingsPanel = closeSettings;"),
                "Other needs the normal Settings close/reset lifecycle when switching surfaces");
        assertTrue(other.contains("typeof window.closeSettingsPanel === 'function'"),
                "Opening Other while Settings is visible must use the Settings close lifecycle");
        assertTrue(other.contains("window.closeSettingsPanel();"),
                "Other must close Settings before moving a tab panel into its own surface");
    }

    private String resourceText(String path) throws IOException {
        try (InputStream input = getClass().getResourceAsStream(path)) {
            if (input == null) throw new IOException("Missing test resource: " + path);
            java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int length;
            while ((length = input.read(buffer)) >= 0) output.write(buffer, 0, length);
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}

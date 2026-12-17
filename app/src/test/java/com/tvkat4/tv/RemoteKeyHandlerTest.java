package com.tvkat4.tv;

import android.view.KeyEvent;

import com.tvkat4.tv.ui.RemoteKeyHandler;

import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RemoteKeyHandlerTest {

    private static final class FakeUiState implements RemoteKeyHandler.UiState {
        boolean exitVisible;
        boolean drawerOpen;
        boolean errorVisible;
        boolean osdVisible;
        boolean focusChannels;
        boolean focusCategories;
        boolean focusSearch;
        boolean focusOsd;
        boolean retryFocused;
        boolean errorLogsFocused;

        @Override public boolean isExitDialogVisible() { return exitVisible; }
        @Override public boolean isDrawerOpen() { return drawerOpen; }
        @Override public boolean isErrorVisible() { return errorVisible; }
        @Override public boolean isOsdVisible() { return osdVisible; }
        @Override public boolean isFocusInsideChannelsList() { return focusChannels; }
        @Override public boolean isFocusInsideCategoriesList() { return focusCategories; }
        @Override public boolean isFocusInsideSearchInput() { return focusSearch; }
        @Override public boolean isFocusInsideOsdControls() { return focusOsd; }
        @Override public boolean isRetryFocused() { return retryFocused; }
        @Override public boolean isErrorLogsFocused() { return errorLogsFocused; }
    }

    private FakeUiState ui;
    private String lastAction = "";
    private int tunedChannel = -1;
    private RemoteKeyHandler handler;

    @Before
    public void setUp() {
        ui = new FakeUiState();
        handler = new RemoteKeyHandler(ui, new RemoteKeyHandler.Callbacks() {
            @Override public void hideExitDialog() { lastAction = "hideExit"; }
            @Override public void showExitDialog() { lastAction = "showExit"; }
            @Override public void showDrawer() { lastAction = "showDrawer"; }
            @Override public void hideDrawer() { lastAction = "hideDrawer"; }
            @Override public void focusCategoriesList() { lastAction = "focusCategories"; }
            @Override public void focusChannelsList() { lastAction = "focusChannels"; }
            @Override public void focusOsdControls() { lastAction = "focusOsd"; }
            @Override public void hideOsd() { lastAction = "hideOsd"; }
            @Override public void hideErrorOverlay() { lastAction = "hideError"; }
            @Override public void focusRetryButton() { lastAction = "focusRetry"; }
            @Override public void focusErrorLogsButton() { lastAction = "focusErrorLogs"; }
            @Override public void triggerRetryClick() { lastAction = "clickRetry"; }
            @Override public void triggerErrorLogsClick() { lastAction = "clickErrorLogs"; }
            @Override public void playFocusedChannelInDrawer() { lastAction = "playDrawer"; }
            @Override public void switchNextChannel() { lastAction = "next"; }
            @Override public void switchPreviousChannel() { lastAction = "prev"; }
            @Override public void cycleAspectRatio() { lastAction = "aspect"; }
            @Override public void openErrorLogs() { lastAction = "openLogs"; }
            @Override public void onNumberInputChanged(String bufferText) { lastAction = "num:" + bufferText; }
            @Override public void onNumberInputCleared() { lastAction = "numClear"; }
            @Override public void tuneToChannelNumber(int number) { tunedChannel = number; lastAction = "tune:" + number; }
            @Override public void showInvalidChannelMessage(int number) { lastAction = "invalid:" + number; }
        });
    }

    @Test
    public void numericInputAccumulatesAndBackCancelsBeforeExit() {
        assertTrue(handler.handleKeyDown(KeyEvent.KEYCODE_1, 0, 1000L));
        assertTrue(handler.handleKeyDown(KeyEvent.KEYCODE_4, 0, 1100L));
        assertEquals("14", handler.getNumberBufferText());

        // Back cancels numeric input instead of showing exit dialog
        assertTrue(handler.handleKeyDown(KeyEvent.KEYCODE_BACK, 0, 1200L));
        assertEquals("", handler.getNumberBufferText());
        assertEquals("numClear", lastAction);

        // Next Back shows exit dialog
        assertTrue(handler.handleKeyDown(KeyEvent.KEYCODE_BACK, 0, 1300L));
        assertEquals("showExit", lastAction);
    }

    @Test
    public void drawerTwoColumnNavigationMovesBetweenChannelsAndCategories() {
        ui.drawerOpen = true;
        ui.focusChannels = true;
        assertTrue(handler.handleDispatchKeyDown(KeyEvent.KEYCODE_DPAD_LEFT));
        assertEquals("focusCategories", lastAction);

        ui.focusChannels = false;
        ui.focusCategories = true;
        assertTrue(handler.handleDispatchKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT));
        assertEquals("focusChannels", lastAction);

        assertTrue(handler.handleDispatchKeyDown(KeyEvent.KEYCODE_DPAD_LEFT));
        assertEquals("hideDrawer", lastAction);
    }

    @Test
    public void searchInputDoesNotHijackLeftKeyWhenTyping() {
        ui.drawerOpen = true;
        ui.focusSearch = true;
        assertFalse(handler.handleDispatchKeyDown(KeyEvent.KEYCODE_DPAD_LEFT));
        assertTrue(handler.handleDispatchKeyDown(KeyEvent.KEYCODE_BACK));
        assertEquals("hideDrawer", lastAction);
    }
}

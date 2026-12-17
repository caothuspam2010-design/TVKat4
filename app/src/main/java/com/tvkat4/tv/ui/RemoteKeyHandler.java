package com.tvkat4.tv.ui;

import android.view.KeyEvent;

/**
 * Pure key-event state machine and D-pad router for TVKat4.
 * Decoupled from Android Views so all remote navigation paths can be unit-tested in JVM.
 */
public class RemoteKeyHandler {

    public interface UiState {
        boolean isExitDialogVisible();
        boolean isDrawerOpen();
        boolean isErrorVisible();
        boolean isOsdVisible();
        boolean isFocusInsideChannelsList();
        boolean isFocusInsideCategoriesList();
        boolean isFocusInsideSearchInput();
        boolean isFocusInsideOsdControls();
        boolean isRetryFocused();
        boolean isErrorLogsFocused();
    }

    public interface Callbacks {
        void hideExitDialog();
        void showExitDialog();
        void showDrawer();
        void hideDrawer();
        void focusCategoriesList();
        void focusChannelsList();
        void focusOsdControls();
        void hideOsd();
        void hideErrorOverlay();
        void focusRetryButton();
        void focusErrorLogsButton();
        void triggerRetryClick();
        void triggerErrorLogsClick();
        void playFocusedChannelInDrawer();
        void switchNextChannel();
        void switchPreviousChannel();
        void cycleAspectRatio();
        void openErrorLogs();
        void onNumberInputChanged(String bufferText);
        void onNumberInputCleared();
        void tuneToChannelNumber(int number);
        void showInvalidChannelMessage(int number);
    }

    private static final long MIN_KEY_REPEAT_INTERVAL_MS = 120L;

    private final UiState ui;
    private final Callbacks callbacks;
    private final StringBuilder numberBuffer = new StringBuilder();
    private long lastKeySwitchTimeMs = 0L;

    public RemoteKeyHandler(UiState ui, Callbacks callbacks) {
        this.ui = ui;
        this.callbacks = callbacks;
    }

    public String getNumberBufferText() {
        return numberBuffer.toString();
    }

    public void commitNumberBuffer() {
        if (numberBuffer.length() == 0) {
            return;
        }
        try {
            int num = Integer.parseInt(numberBuffer.toString());
            callbacks.tuneToChannelNumber(num);
        } catch (NumberFormatException ignored) {
        } finally {
            clearNumberBuffer();
        }
    }

    public void clearNumberBuffer() {
        if (numberBuffer.length() > 0) {
            numberBuffer.setLength(0);
            callbacks.onNumberInputCleared();
        }
    }

    public boolean handleDispatchKeyDown(int keyCode) {
        if (!ui.isDrawerOpen() || ui.isExitDialogVisible()) {
            return false;
        }

        if (ui.isFocusInsideSearchInput()) {
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                callbacks.hideDrawer();
                return true;
            }
            return false;
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            if (ui.isFocusInsideChannelsList() || ui.isFocusInsideCategoriesList()) {
                return false;
            }
            return false;
        }

        if (keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER || keyCode == KeyEvent.KEYCODE_BUTTON_A) {
            if (ui.isFocusInsideChannelsList()) {
                callbacks.playFocusedChannelInDrawer();
                return true;
            }
            return false;
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            if (ui.isFocusInsideChannelsList()) {
                callbacks.focusCategoriesList();
                return true;
            }
            if (ui.isFocusInsideCategoriesList()) {
                callbacks.hideDrawer();
                return true;
            }
            return false;
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (ui.isFocusInsideCategoriesList()) {
                callbacks.focusChannelsList();
                return true;
            }
            return false;
        }

        if (keyCode == KeyEvent.KEYCODE_BACK) {
            callbacks.hideDrawer();
            return true;
        }

        return false;
    }

    public boolean handleKeyDown(int keyCode, int repeatCount, long nowMs) {
        if (ui.isExitDialogVisible()) {
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                callbacks.hideExitDialog();
                return true;
            }
            return false;
        }

        if (ui.isDrawerOpen()) {
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                callbacks.hideDrawer();
                return true;
            }
            return false;
        }

        if (repeatCount > 0) {
            if (nowMs - lastKeySwitchTimeMs < MIN_KEY_REPEAT_INTERVAL_MS) {
                return true;
            }
            lastKeySwitchTimeMs = nowMs;
        }

        if (ui.isErrorVisible()) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                if (ui.isErrorLogsFocused()) {
                    callbacks.triggerErrorLogsClick();
                } else {
                    callbacks.triggerRetryClick();
                }
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && !ui.isErrorLogsFocused()) {
                callbacks.focusErrorLogsButton();
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (ui.isErrorLogsFocused()) {
                    callbacks.focusRetryButton();
                    return true;
                }
                callbacks.hideErrorOverlay();
                callbacks.showDrawer();
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_MENU) {
                callbacks.hideErrorOverlay();
                callbacks.showDrawer();
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_CHANNEL_UP) {
                callbacks.hideErrorOverlay();
                callbacks.switchNextChannel();
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN || keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN) {
                callbacks.hideErrorOverlay();
                callbacks.switchPreviousChannel();
                return true;
            }
        }

        if (ui.isFocusInsideOsdControls()) {
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                callbacks.hideOsd();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_CHANNEL_UP || keyCode == KeyEvent.KEYCODE_PAGE_UP) {
                callbacks.switchNextChannel();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN || keyCode == KeyEvent.KEYCODE_PAGE_DOWN) {
                callbacks.switchPreviousChannel();
                return true;
            }
            return false;
        }

        if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9) {
            if (numberBuffer.length() >= 3) {
                numberBuffer.setLength(0);
            }
            numberBuffer.append(keyCode - KeyEvent.KEYCODE_0);
            callbacks.onNumberInputChanged(numberBuffer.toString());
            return true;
        }

        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
                if (numberBuffer.length() > 0) {
                    commitNumberBuffer();
                    return true;
                }
                callbacks.showDrawer();
                return true;

            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_CHANNEL_UP:
            case KeyEvent.KEYCODE_PAGE_UP:
                callbacks.switchNextChannel();
                return true;

            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
            case KeyEvent.KEYCODE_PAGE_DOWN:
                callbacks.switchPreviousChannel();
                return true;

            case KeyEvent.KEYCODE_DPAD_LEFT:
                callbacks.showDrawer();
                return true;

            case KeyEvent.KEYCODE_DPAD_RIGHT:
                callbacks.cycleAspectRatio();
                return true;

            case KeyEvent.KEYCODE_MENU:
                if (ui.isOsdVisible()) {
                    callbacks.focusOsdControls();
                } else {
                    callbacks.cycleAspectRatio();
                }
                return true;

            case KeyEvent.KEYCODE_INFO:
                callbacks.openErrorLogs();
                return true;

            case KeyEvent.KEYCODE_BACK:
                if (numberBuffer.length() > 0) {
                    clearNumberBuffer();
                    return true;
                }
                if (ui.isOsdVisible()) {
                    callbacks.hideOsd();
                    return true;
                }
                callbacks.showExitDialog();
                return true;

            default:
                return false;
        }
    }
}

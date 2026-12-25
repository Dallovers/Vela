package com.dallovers.phoneagent.secondary;

import android.view.Surface;

interface IVelaDisplayShellService {
    int createVirtualDisplay(String name, int width, int height, int densityDpi);
    boolean destroyVirtualDisplay(int displayId);
    int getActiveVirtualDisplayId();
    boolean attachPreviewSurface(int displayId, in Surface surface);
    boolean detachPreviewSurface(int displayId);
    String launchPackageOnDisplay(int displayId, String packageName, String componentName);
    String launchSettingsOnDisplay(int displayId);
    boolean sendKeyEventOnDisplay(int displayId, int keyCode);
    boolean injectTapOnDisplay(int displayId, int x, int y);
    boolean injectSwipeOnDisplay(int displayId, int startX, int startY, int endX, int endY, int durationMs);
    boolean pasteTextOnDisplay(int displayId, String text);
    String moveTopTaskToMainDisplay(int sourceDisplayId);
    /** Grants one of Vela's own permission gates without opening Settings; "OK:..." or "ERR:...". */
    String grantQuickPermission(String kind);
    void destroy();
}

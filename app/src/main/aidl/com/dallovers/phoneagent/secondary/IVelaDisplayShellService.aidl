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
    String moveTopTaskToMainDisplay(int sourceDisplayId);
    void destroy();
}

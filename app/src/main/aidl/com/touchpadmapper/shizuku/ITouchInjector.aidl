package com.touchpadmapper.shizuku;

interface ITouchInjector {
    void destroy();
    boolean startCapture(String configJson, int screenWidth, int screenHeight);
    void updateConfig(String configJson, int screenWidth, int screenHeight);
    void stopCapture();
    boolean isCapturing();
    String listInputDevices();
    void startKeyRecord();
    int pollRecordedKey();
    boolean isMouseAimLocked();
    void setMouseAimLocked(boolean locked);
}

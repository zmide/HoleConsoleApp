package com.tzmax.xhole.bridge;

interface IDevToolsBridge {
    void destroy() = 16777114;

    int getUid() = 1;

    String listDevToolsSocketsJson() = 2;

    String startForwardJson(String socketName, int preferredPort) = 3;

    boolean stopForward(int localPort) = 4;

    void stopAllForwards() = 5;

    String getActiveForwardsJson() = 6;
}

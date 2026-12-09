package io.udp2tcp.core;

public enum TunnelState {
    IDLE("未启动"),
    STARTING("启动中"),
    WAITING("等待连接"),
    CONNECTED("已连接"),
    STOPPING("正在停止"),
    ERROR("错误");

    private final String label;

    TunnelState(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}

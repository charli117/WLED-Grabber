package com.abrenoch.wledgrabber.common.network.ps5;

/** Immutable discovery snapshot for a PS5 on the local network. */
public final class Ps5DiscoveredConsole {
    private final Ps5Status status;
    private final String host;
    private final String hostId;
    private final String hostName;
    private final String hostType;
    private final String systemVersion;

    public Ps5DiscoveredConsole(Ps5Status status, String host, String hostId,
                                String hostName, String hostType, String systemVersion) {
        this.status = status == null ? Ps5Status.UNREACHABLE : status;
        this.host = host == null ? "" : host.trim();
        this.hostId = hostId == null ? "" : hostId.trim();
        this.hostName = hostName == null ? "" : hostName.trim();
        this.hostType = hostType == null ? "" : hostType.trim();
        this.systemVersion = systemVersion == null ? "" : systemVersion.trim();
    }

    public static Ps5DiscoveredConsole unreachable(String host) {
        return new Ps5DiscoveredConsole(Ps5Status.UNREACHABLE, host, "", "", "", "");
    }

    public Ps5Status status() {
        return status;
    }

    public boolean isReady() {
        return status == Ps5Status.READY;
    }

    public String host() {
        return host;
    }

    public String hostId() {
        return hostId;
    }

    public String hostName() {
        return hostName;
    }

    public String hostType() {
        return hostType;
    }

    public String systemVersion() {
        return systemVersion;
    }
}

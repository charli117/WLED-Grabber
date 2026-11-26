package com.abrenoch.wledgrabber.common.network.ps5;

/** Availability state reported by PS5 Device Discovery Protocol (UDP 9302). */
public enum Ps5Status {
    READY,
    STANDBY,
    UNREACHABLE
}

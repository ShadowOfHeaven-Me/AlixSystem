package alix.common.connection.vpn.check;

import alix.common.connection.vpn.IPInfo;

import java.util.function.Supplier;

public final class CheckResultHolder {

    public static final CheckResultHolder UNAVAILABLE = new CheckResultHolder(CheckResult.UNAVAILABLE, null, null);

    private final CheckResult status;
    private final IPInfo info;
    private final String failureReason;

    private CheckResultHolder(CheckResult status, IPInfo info, String failureReason) {
        this.status = status;
        this.info = info;
        this.failureReason = failureReason;
    }

    public static CheckResultHolder unavailable(String failureReason) {
        return CheckComposer.DEBUG ? new CheckResultHolder(CheckResult.UNAVAILABLE, null, failureReason) : UNAVAILABLE;
    }

    public static CheckResultHolder unavailable(Supplier<String> failureReasonSupplier) {
        return CheckComposer.DEBUG ? new CheckResultHolder(CheckResult.UNAVAILABLE, null, failureReasonSupplier.get()) : UNAVAILABLE;
    }

    public static CheckResultHolder proxy(IPInfo info) {
        return new CheckResultHolder(CheckResult.PROXY, info, null);
    }

    public static CheckResultHolder nonProxy(IPInfo info) {
        return new CheckResultHolder(CheckResult.NON_PROXY, info, null);
    }

    public CheckResult getStatus() {
        return status;
    }

    public IPInfo getInfo() {
        return info;
    }

    public String getFailureReason() {
        return failureReason;
    }
}
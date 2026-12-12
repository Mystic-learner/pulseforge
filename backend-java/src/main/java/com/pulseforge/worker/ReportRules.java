package com.pulseforge.worker;

public final class ReportRules {
    private ReportRules() {}

    public static final String RULE_SET_VERSION = "1.0";

    public static final int    TREND_MIN_SECONDS_PER_END    = 8;
    public static final int    TREND_MIN_REQUESTS_PER_SECOND = 5;
    public static final double TREND_RISE_THRESHOLD          = 0.50;
    public static final double TREND_FALL_THRESHOLD          = 0.33;

    public static final int    TAIL_MIN_REQUESTS  = 100;
    public static final double TAIL_RATIO         = 5.0;

    public static final double LOAD_LOW_USERS_FRACTION    = 0.25;
    public static final double LOAD_HIGH_USERS_FRACTION   = 0.90;
    public static final int    LOAD_MIN_SECONDS_PER_GROUP = 5;
    public static final double LOAD_SENSITIVITY_RATIO     = 1.5;

    public static final double THROUGHPUT_FLAT_USER_RATIO = 2.0;
    public static final double THROUGHPUT_FLAT_RATIO      = 1.2;

    public static final int LOW_SAMPLE_SIZE_THRESHOLD = 100;
}

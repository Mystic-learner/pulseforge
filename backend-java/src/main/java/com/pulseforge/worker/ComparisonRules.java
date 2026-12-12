package com.pulseforge.worker;

public final class ComparisonRules {
    public static final String RULE_SET_VERSION = "1.0";
    public static final int    POS_MIN_REQUESTS_PER_SECOND = 5;
    public static final int    POS_HIGH_MIN_SECONDS        = 15;
    public static final int    POS_MEDIUM_MIN_SECONDS      = 10;
    public static final double POS_HIGH_THRESHOLD          = 0.85;
    public static final double POS_MEDIUM_THRESHOLD        = 0.70;
    public static final double Z_HIGH_THRESHOLD            = 3.0;
    public static final double Z_MEDIUM_THRESHOLD          = 2.0;
    public static final int    MAX_DAYS_APART              = 30;
    public static final double CAPACITY_REGRESSION_MIN_DROP_PCT = 0.10;
    private ComparisonRules() {}
}

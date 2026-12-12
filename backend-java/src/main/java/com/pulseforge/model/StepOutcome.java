package com.pulseforge.model;

import java.util.List;

public final class StepOutcome {
    private StepOutcome() {}

    public enum Outcome {
        BREAKING_POINT_FOUND,
        FAILS_AT_START,
        NO_BREAK_WITHIN_LIMIT,
        UNCONFIRMED_BREAK,
        INSUFFICIENT_DATA,
        CANCELLED
    }

    public record Result(Outcome outcome, Integer safeUsers, Integer breakUsers) {}

    public static Result derive(StepPlan plan, List<RunStep> steps, boolean cancelled) {
        if (steps.isEmpty()) {
            return cancelled ? new Result(Outcome.CANCELLED, null, null)
                             : new Result(Outcome.INSUFFICIENT_DATA, null, null);
        }

        boolean hasEvaluable = steps.stream().anyMatch(
            s -> s.verdict() == StepVerdict.Verdict.PASS || s.verdict() == StepVerdict.Verdict.FAIL);
        if (!hasEvaluable) {
            return cancelled ? new Result(Outcome.CANCELLED, null, null)
                             : new Result(Outcome.INSUFFICIENT_DATA, null, null);
        }

        int consecutiveFails = 0;
        int streakStartIndex = -1;

        for (int i = 0; i < steps.size(); i++) {
            RunStep step = steps.get(i);
            if (step.verdict() == StepVerdict.Verdict.FAIL) {
                if (consecutiveFails == 0) streakStartIndex = i;
                consecutiveFails++;
                if (consecutiveFails >= plan.confirmSteps()) {
                    int breakUsers = steps.get(streakStartIndex).users();
                    Integer safeUsers = null;
                    for (int j = streakStartIndex - 1; j >= 0; j--) {
                        if (steps.get(j).verdict() == StepVerdict.Verdict.PASS) {
                            safeUsers = steps.get(j).users();
                            break;
                        }
                    }
                    if (safeUsers == null) {
                        return new Result(Outcome.FAILS_AT_START, null, breakUsers);
                    }
                    return new Result(Outcome.BREAKING_POINT_FOUND, safeUsers, breakUsers);
                }
            } else {
                consecutiveFails = 0;
                streakStartIndex = -1;
            }
        }

        if (cancelled) {
            Integer safeUsers = null;
            for (int j = steps.size() - 1; j >= 0; j--) {
                if (steps.get(j).verdict() == StepVerdict.Verdict.PASS) {
                    safeUsers = steps.get(j).users();
                    break;
                }
            }
            return new Result(Outcome.CANCELLED, safeUsers, null);
        }

        if (consecutiveFails > 0) {
            return new Result(Outcome.UNCONFIRMED_BREAK, null, null);
        }

        return new Result(Outcome.NO_BREAK_WITHIN_LIMIT, null, null);
    }
}

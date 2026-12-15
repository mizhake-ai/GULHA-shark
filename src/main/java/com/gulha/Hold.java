package com.gulha;

/** Path of the jaws (ahead, up, left) during each way of devouring. Shared by logic and animation. */
public final class Hold {
    public static final int TOSS = 0, GULP = 1, SLAM = 2, SPIT_SIDE = 3, SPIT_DOWN = 4;

    public static int length(int kind) {
        return switch (kind) {
            case TOSS -> 74;
            case GULP -> 50;
            case SLAM -> 64;
            case SPIT_SIDE -> 28;
            default -> 30;
        };
    }

    public static double[] mouth(int kind, float t) {
        double ahead = 6.5, up = 6, left = 0;
        if (kind == TOSS) {
            if (t < 36) {
                left = 2.4 * Math.sin(t * 0.6);
            } else if (t < 56) {
                up = 7 + (t - 36) * 0.4;
            } else {
                // The prey flies up and drops back into the open jaws.
                double k = (t - 56) / 18.0;
                up = 15 - 8 * k * k;
            }
        } else if (kind == GULP) {
            if (t < 28) {
                left = 2.0 * Math.sin(t * 0.55);
            } else {
                double k = Math.min(1, (t - 28) / 16.0);
                up = 6 + 3.5 * k;
                ahead = 6.5 - 2.0 * k;
            }
        } else if (kind == SLAM) {
            if (t < 20) {
                up = 6 + 3 * Math.min(1, t / 14.0);
            } else if (t < 28) {
                up = 9 - 8.3 * (t - 20) / 8.0;
            } else if (t < 46) {
                up = 0.7;
            } else {
                up = 0.7 + 7 * Math.min(1, (t - 46) / 14.0);
            }
        } else if (kind == SPIT_SIDE) {
            left = 3.0 * Math.sin(t * 0.7);
        } else {
            up = t < 16 ? 6 + 3 * t / 16.0 : Math.max(1.5, 9 - (t - 16) * 0.8);
        }
        return new double[]{ahead, up, left};
    }

    private Hold() { }
}

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Playtech Summer 2026 - Attention Economy Bid
 *
 * This bot targets "Video Games" again and uses a value estimate shaped after
 * the public test harness. The bidding policy is conservative on price and
 * aims to clear the 30% spend floor without paying for weak impressions.
 */
public class BiddingBot {

    private static final String AD_CATEGORY = "Video Games";
    private static final int TARGET_CATEGORY_INDEX = 4;

    private static final long ASSUMED_DECISIVE_ROUNDS = 120_000L;
    private static final double OFFICIAL_FLOOR_FRACTION = 0.30;
    private static final double TARGET_SPEND_FRACTION = 0.34;
    private static final double RESERVE_FRACTION = 0.01;
    private static final double SUBSCRIBED_BONUS = 0.17;
    private static final double MIN_CONTEXT_WEIGHT = 0.161;

    private static final double[] INTEREST_POSITION_WEIGHTS = {1.0, 0.44, 0.225};

    private static final double[][] VIDEO_CATEGORY_MATCH = {
            {1.00, 0.28, 0.20, 0.10, 0.25, 0.40, 0.45, 0.10, 0.19},
            {0.28, 1.00, 0.25, 0.30, 0.35, 0.19, 0.10, 0.28, 0.20},
            {0.20, 0.25, 1.00, 0.30, 0.50, 0.28, 0.28, 0.30, 0.19},
            {0.10, 0.30, 0.30, 1.00, 0.28, 0.20, 0.25, 0.50, 0.25},
            {0.25, 0.35, 0.50, 0.28, 1.00, 0.30, 0.10, 0.19, 0.10},
            {0.40, 0.19, 0.28, 0.20, 0.30, 1.00, 0.50, 0.25, 0.19},
            {0.45, 0.10, 0.28, 0.25, 0.10, 0.50, 1.00, 0.35, 0.10},
            {0.10, 0.28, 0.30, 0.50, 0.19, 0.25, 0.35, 1.00, 0.28},
            {0.19, 0.20, 0.19, 0.25, 0.10, 0.19, 0.10, 0.28, 1.00}
    };

    private static final double[][] AGE_CATEGORY_MULTIPLIER_MALE = {
            {0.45, 0.40, 0.28, 0.10, 0.60, 0.25, 0.05, 0.05, 0.05},
            {0.50, 0.50, 0.05, 0.20, 0.55, 0.20, 0.05, 0.28, 0.30},
            {0.30, 0.45, 0.25, 0.40, 0.35, 0.10, 0.05, 0.25, 0.45},
            {0.20, 0.40, 0.45, 0.50, 0.20, 0.05, 0.05, 0.30, 0.50},
            {0.28, 0.30, 0.25, 0.45, 0.10, 0.05, 0.05, 0.35, 0.40},
            {0.28, 0.20, 0.20, 0.35, 0.05, 0.05, 0.05, 0.40, 0.30}
    };

    private static final double[][] AGE_CATEGORY_MULTIPLIER_FEMALE = {
            {0.50, 0.28, 0.28, 0.28, 0.30, 0.50, 0.45, 0.28, 0.19},
            {0.50, 0.28, 0.19, 0.20, 0.20, 0.40, 0.55, 0.25, 0.10},
            {0.30, 0.28, 0.40, 0.30, 0.28, 0.25, 0.45, 0.40, 0.30},
            {0.20, 0.10, 0.50, 0.40, 0.10, 0.28, 0.35, 0.50, 0.30},
            {0.28, 0.10, 0.30, 0.40, 0.19, 0.10, 0.25, 0.50, 0.25},
            {0.28, 0.10, 0.25, 0.30, 0.19, 0.10, 0.20, 0.50, 0.20}
    };

    private final long initialBudget;
    private long ebucks;
    private long spentByWins;
    private int roundsPlayed;
    private int summariesSeen;
    private double recentEfficiency = 0.55;
    private double aggression = 1.0;

    private static final class Impression {
        int videoCategoryIndex = -1;
        long viewCount;
        long commentCount;
        int ageIndex = 2;
        boolean male = true;
        boolean subscribed;
        final int[] interestCategoryIndexes = {-1, -1, -1};
        int interestCount;

        void reset() {
            videoCategoryIndex = -1;
            viewCount = 0L;
            commentCount = 0L;
            ageIndex = 2;
            male = true;
            subscribed = false;
            interestCategoryIndexes[0] = -1;
            interestCategoryIndexes[1] = -1;
            interestCategoryIndexes[2] = -1;
            interestCount = 0;
        }
    }

    BiddingBot(long budget) {
        this.initialBudget = budget;
        this.ebucks = budget;
    }

    private static double clamp(double value, double min, double max) {
        if (value < min) {
            return min;
        }
        if (value > max) {
            return max;
        }
        return value;
    }

    private static int categoryIndex(String category) {
        switch (category) {
            case "Music":
                return 0;
            case "Sports":
                return 1;
            case "Kids":
                return 2;
            case "DIY":
                return 3;
            case "Video Games":
                return 4;
            case "ASMR":
                return 5;
            case "Beauty":
                return 6;
            case "Cooking":
                return 7;
            case "Finance":
                return 8;
            default:
                return -1;
        }
    }

    private static int ageIndex(String age) {
        switch (age) {
            case "13-17":
                return 0;
            case "18-24":
                return 1;
            case "25-34":
                return 2;
            case "35-44":
                return 3;
            case "45-54":
                return 4;
            case "55+":
                return 5;
            default:
                return 2;
        }
    }

    private static long parseLongSafe(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private static void parseInterests(String value, Impression impression) {
        int start = 0;
        int count = 0;
        while (start <= value.length() && count < 3) {
            int separator = value.indexOf(';', start);
            if (separator < 0) {
                separator = value.length();
            }
            String part = value.substring(start, separator).trim();
            if (!part.isEmpty()) {
                impression.interestCategoryIndexes[count] = categoryIndex(part);
                count++;
            }
            if (separator >= value.length()) {
                break;
            }
            start = separator + 1;
        }
        impression.interestCount = count;
    }

    private static void assignField(Impression impression, String key, String value) {
        switch (key) {
            case "video.category":
                impression.videoCategoryIndex = categoryIndex(value);
                break;
            case "video.viewCount":
                impression.viewCount = parseLongSafe(value);
                break;
            case "video.commentCount":
                impression.commentCount = parseLongSafe(value);
                break;
            case "viewer.subscribed":
                impression.subscribed = "Y".equals(value);
                break;
            case "viewer.age":
                impression.ageIndex = ageIndex(value);
                break;
            case "viewer.gender":
                impression.male = !"F".equals(value);
                break;
            case "viewer.interests":
                parseInterests(value, impression);
                break;
            default:
                break;
        }
    }

    private static void parseImpression(String line, Impression impression) {
        impression.reset();
        int start = 0;
        while (start < line.length()) {
            int comma = line.indexOf(',', start);
            if (comma < 0) {
                comma = line.length();
            }
            int equals = line.indexOf('=', start);
            if (equals > start && equals < comma) {
                String key = line.substring(start, equals).trim();
                String value = line.substring(equals + 1, comma).trim();
                assignField(impression, key, value);
            }
            start = comma + 1;
        }
    }

    private static int baseValueForViews(long viewCount) {
        if (viewCount <= 99L) {
            return 11;
        }
        if (viewCount <= 999L) {
            return 21;
        }
        if (viewCount <= 4_999L) {
            return 8;
        }
        if (viewCount <= 24_999L) {
            return 32;
        }
        if (viewCount <= 99_999L) {
            return 20;
        }
        if (viewCount <= 499_999L) {
            return 37;
        }
        if (viewCount <= 1_999_999L) {
            return 41;
        }
        if (viewCount <= 7_999_999L) {
            return 22;
        }
        if (viewCount <= 24_999_999L) {
            return 37;
        }
        if (viewCount <= 74_999_999L) {
            return 14;
        }
        return 21;
    }

    private static double ageGenderWeight(Impression impression) {
        double[][] weights = impression.male
                ? AGE_CATEGORY_MULTIPLIER_MALE
                : AGE_CATEGORY_MULTIPLIER_FEMALE;
        int videoCategoryIndex = Math.max(0, impression.videoCategoryIndex);
        return weights[impression.ageIndex][videoCategoryIndex];
    }

    private static double interestWeight(int interestCategoryIndex, int videoCategoryIndex) {
        if (interestCategoryIndex < 0 || videoCategoryIndex < 0) {
            return 0.0;
        }
        return VIDEO_CATEGORY_MATCH[interestCategoryIndex][videoCategoryIndex];
    }

    private int estimateValue(Impression impression) {
        int videoCategoryIndex = Math.max(0, impression.videoCategoryIndex);
        double baseValue = baseValueForViews(impression.viewCount);
        double engagementBoost =
                (9_999.0 + (15.0 * (double) impression.commentCount))
                        / (9_999.0 + (double) impression.viewCount);

        double audienceWeight = impression.subscribed ? SUBSCRIBED_BONUS : 0.0;
        for (int i = 0; i < impression.interestCount; i++) {
            audienceWeight += interestWeight(impression.interestCategoryIndexes[i], videoCategoryIndex)
                    * INTEREST_POSITION_WEIGHTS[i];
        }
        audienceWeight += ageGenderWeight(impression);

        double contextWeight = Math.max(
                MIN_CONTEXT_WEIGHT,
                VIDEO_CATEGORY_MATCH[TARGET_CATEGORY_INDEX][videoCategoryIndex]
        );

        double estimatedValue = Math.ceil(baseValue * (1.0 + engagementBoost) * audienceWeight * contextWeight);
        return (int) Math.max(0.0, estimatedValue);
    }

    private double spendProgress() {
        return Math.min(1.0, roundsPlayed / (double) ASSUMED_DECISIVE_ROUNDS);
    }

    private double pacePressure() {
        double targetSpent = TARGET_SPEND_FRACTION * initialBudget * spendProgress();
        double missingSpend = targetSpent - spentByWins;
        return clamp(missingSpend / (initialBudget * 0.06), -1.0, 1.25);
    }

    private double floorUrgency() {
        long floorSpend = (long) (initialBudget * OFFICIAL_FLOOR_FRACTION);
        long missing = floorSpend - spentByWins;
        if (missing <= 0L) {
            return 0.0;
        }
        return clamp(missing / (double) floorSpend, 0.0, 1.0);
    }

    private double floorChaseBidFraction(int estimatedValue) {
        if (estimatedValue >= 55) {
            return 1.34;
        }
        if (estimatedValue >= 48) {
            return 1.28;
        }
        if (estimatedValue >= 40) {
            return 1.20;
        }
        if (estimatedValue >= 32) {
            return 1.08;
        }
        if (estimatedValue >= 25) {
            return 0.98;
        }
        if (estimatedValue >= 19) {
            return 0.90;
        }
        if (estimatedValue >= 14) {
            return 0.78;
        }
        if (estimatedValue >= 10) {
            return 0.64;
        }
        if (estimatedValue >= 7) {
            return 0.44;
        }
        if (estimatedValue >= 5) {
            return 0.28;
        }
        return 0.0;
    }

    private double profitBidFraction(int estimatedValue) {
        if (estimatedValue >= 55) {
            return 0.88;
        }
        if (estimatedValue >= 48) {
            return 0.82;
        }
        if (estimatedValue >= 40) {
            return 0.76;
        }
        if (estimatedValue >= 32) {
            return 0.68;
        }
        if (estimatedValue >= 25) {
            return 0.58;
        }
        if (estimatedValue >= 19) {
            return 0.48;
        }
        if (estimatedValue >= 14) {
            return 0.38;
        }
        if (estimatedValue >= 10) {
            return 0.28;
        }
        if (estimatedValue >= 7) {
            return 0.16;
        }
        return 0.0;
    }

    private long openingBid(long maxBid, int estimatedValue, double pacePressure, boolean chasingFloor) {
        if (maxBid <= 1L) {
            return maxBid;
        }
        if (chasingFloor && estimatedValue >= 32) {
            return Math.min(maxBid, 5L);
        }
        if (chasingFloor && estimatedValue >= 24) {
            return Math.min(maxBid, 3L);
        }
        if (chasingFloor && estimatedValue >= 18 && pacePressure > 0.75) {
            return Math.min(maxBid, 3L);
        }
        if (chasingFloor && estimatedValue >= 14) {
            return Math.min(maxBid, 2L);
        }
        if (estimatedValue >= 28 && pacePressure > 0.65) {
            return Math.min(maxBid, 3L);
        }
        if (estimatedValue >= 18) {
            return Math.min(maxBid, 2L);
        }
        return 1L;
    }

    private String computeBid(Impression impression) {
        if (ebucks <= 0L) {
            return "0 0";
        }

        long reserve = Math.max(1L, Math.round(initialBudget * RESERVE_FRACTION));
        long spendable = ebucks - reserve;
        if (spendable <= 0L) {
            return "0 0";
        }

        int estimatedValue = estimateValue(impression);
        double pressure = pacePressure();
        double urgency = floorUrgency();
        boolean chasingFloor = spentByWins < (long) (initialBudget * OFFICIAL_FLOOR_FRACTION);
        double bidFraction = chasingFloor
                ? floorChaseBidFraction(estimatedValue)
                : profitBidFraction(estimatedValue);

        bidFraction += pressure > 0.0 ? 0.12 * pressure : 0.05 * pressure;
        bidFraction *= aggression;

        if (!chasingFloor && recentEfficiency < 0.35) {
            bidFraction -= 0.08;
        } else if (!chasingFloor && recentEfficiency < 0.50) {
            bidFraction -= 0.03;
        } else if (recentEfficiency > 0.75 && spentByWins < (long) (initialBudget * TARGET_SPEND_FRACTION)) {
            bidFraction += 0.04;
        }

        if (estimatedValue >= 24 && pressure > 0.5) {
            bidFraction += 0.03;
        }
        if (chasingFloor && estimatedValue >= 40) {
            bidFraction += 0.12;
        } else if (chasingFloor && estimatedValue >= 30) {
            bidFraction += 0.08;
        } else if (chasingFloor && estimatedValue >= 22) {
            bidFraction += 0.04;
        }
        if (chasingFloor && estimatedValue >= 18) {
            bidFraction += 0.18 * urgency;
        } else if (chasingFloor && estimatedValue >= 10) {
            bidFraction += 0.12 * urgency;
        } else if (chasingFloor && estimatedValue >= 7) {
            bidFraction += 0.08 * urgency;
        }
        if (chasingFloor && estimatedValue >= 18) {
            bidFraction += 0.08;
        }
        if (chasingFloor && estimatedValue >= 10) {
            bidFraction += 0.06;
        }
        if (chasingFloor && pressure > 0.85 && estimatedValue >= 12) {
            bidFraction += 0.10;
        }
        if (chasingFloor && pressure > 0.95 && estimatedValue >= 7) {
            bidFraction += 0.12;
        }

        bidFraction = clamp(bidFraction, 0.0, chasingFloor ? 1.55 : 0.80);
        long maxBid = Math.min(spendable, (long) Math.floor(estimatedValue * bidFraction));
        if (chasingFloor && estimatedValue >= 36) {
            maxBid = Math.min(spendable, maxBid + 10L);
        } else if (chasingFloor && estimatedValue >= 24) {
            maxBid = Math.min(spendable, maxBid + 6L);
        } else if (chasingFloor && estimatedValue >= 14) {
            maxBid = Math.min(spendable, maxBid + 3L);
        }

        if (maxBid <= 0L) {
            if (chasingFloor && estimatedValue >= 7) {
                maxBid = Math.min(spendable, estimatedValue >= 12 ? 4L : 2L);
            } else if (pressure > 0.95 && estimatedValue >= 10) {
                maxBid = Math.min(spendable, 2L);
            } else {
                return "0 0";
            }
        }

        long startBid = openingBid(maxBid, estimatedValue, pressure, chasingFloor);
        return startBid + " " + maxBid;
    }

    private void processSummary(String line) {
        String[] parts = line.split("\\s+");
        if (parts.length < 3) {
            return;
        }

        long points = parseLongSafe(parts[1]);
        long spent = parseLongSafe(parts[2]);
        summariesSeen++;

        if (spent > 0L) {
            recentEfficiency = (double) points / (double) spent;
            if (recentEfficiency < 0.24) {
                aggression *= 0.90;
            } else if (recentEfficiency < 0.35) {
                aggression *= 0.96;
            } else if (recentEfficiency > 0.80 && spentByWins < (long) (initialBudget * TARGET_SPEND_FRACTION)) {
                aggression *= 1.06;
            } else if (recentEfficiency > 0.60 && spentByWins < (long) (initialBudget * TARGET_SPEND_FRACTION)) {
                aggression *= 1.03;
            }
        } else if (pacePressure() > 0.50) {
            aggression *= 1.06;
        }

        if (spentByWins < (long) (initialBudget * OFFICIAL_FLOOR_FRACTION) && pacePressure() > 0.65) {
            aggression *= 1.08;
        }

        aggression = clamp(aggression, 0.70, 1.30);

        double spentPct = (100.0 * spentByWins) / Math.max(1L, initialBudget);
        System.err.printf(
                "[Summary] points=%d spent=%d eff=%.3f aggression=%.2f spentPct=%.1f%%%n",
                points,
                spent,
                recentEfficiency,
                aggression,
                spentPct
        );
    }

    public void run() throws IOException {
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(System.in, StandardCharsets.ISO_8859_1)
        );
        Impression impression = new Impression();

        System.out.println(AD_CATEGORY);
        System.out.flush();

        String line;
        while ((line = reader.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty()) {
                continue;
            }

            if (line.startsWith("S ")) {
                processSummary(line);
                continue;
            }

            if (line.startsWith("W ")) {
                long cost = parseLongSafe(line.substring(2).trim());
                spentByWins += cost;
                ebucks -= cost;
                if (ebucks < 0L) {
                    ebucks = 0L;
                }
                continue;
            }

            if ("L".equals(line)) {
                continue;
            }

            if (line.contains("video.") || line.contains("viewer.")) {
                roundsPlayed++;
                parseImpression(line, impression);
                String bid = computeBid(impression);
                System.out.println(bid);
                System.out.flush();
                continue;
            }

            System.err.println("[Warn] Unknown line: " + line);
        }
    }

    public static void main(String[] args) throws Exception {
        long budget = 10_000_000L;
        if (args.length >= 1) {
            budget = parseLongSafe(args[0]);
            if (budget <= 0L) {
                budget = 10_000_000L;
            }
        }
        new BiddingBot(budget).run();
    }
}

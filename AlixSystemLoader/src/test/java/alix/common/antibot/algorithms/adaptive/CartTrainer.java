package alix.common.antibot.algorithms.adaptive;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Pure-Java CART (Gini impurity) Decision Tree trainer with asymmetric class weights.
 * Strongly penalizes false positives on benign traffic (ordinary players, multi-entry pingers,
 * NAT/CGNAT) while learning clean interpretable rules for flood and botnet detection.
 */
public final class CartTrainer {

    public record Metrics(
            int totalSamples,
            double overallAccuracy,
            double benignFalsePositiveRate,
            double attackDetectionRate,
            Map<TrafficClass, Integer> classTotals,
            Map<TrafficClass, Integer> classCorrect,
            Map<TrafficClass, Integer> benignFalsePositives
    ) {
    }

    private final int maxDepth;
    private final int minSamplesLeaf;
    private final double minImpurityDecrease;
    private final double[] classWeights;

    public CartTrainer(int maxDepth, int minSamplesLeaf, double minImpurityDecrease) {
        this.maxDepth = maxDepth;
        this.minSamplesLeaf = minSamplesLeaf;
        this.minImpurityDecrease = minImpurityDecrease;
        this.classWeights = defaultClassWeights();
    }

    public static double[] defaultClassWeights() {
        double[] w = new double[TrafficClass.values().length];
        for (TrafficClass tc : TrafficClass.values()) {
            w[tc.ordinal()] = switch (tc) {
                case BENIGN_PINGER, BENIGN_NAT_CGNAT -> 16.0;
                case BENIGN_NORMAL -> 14.0;
                case SUSPICIOUS_RATE_LIMIT -> 1.5;
                case ATTACK_INVALID_FLOOD -> 2.0;
                default -> 1.0;
            };
        }
        return w;
    }

    public DecisionTree train(List<TrafficDatasetGenerator.Sample> samples) {
        int[] indices = new int[samples.size()];
        for (int i = 0; i < indices.length; i++) {
            indices[i] = i;
        }
        DecisionTree.Builder builder = DecisionTree.builder();
        NodeDraft root = buildDraft(samples, indices, 0, indices.length, 0, "root");
        NodeDraft pruned = pruneIdenticalLeaves(root);
        emitDraft(pruned, builder);
        return builder.build();
    }

    private static final class NodeDraft {
        final int feature; // -1 for leaf
        final double threshold;
        final NodeDraft left;
        final NodeDraft right;
        final TrafficClass leafClass;
        final String reason;

        NodeDraft(int feature, double threshold, NodeDraft left, NodeDraft right) {
            this.feature = feature;
            this.threshold = threshold;
            this.left = left;
            this.right = right;
            this.leafClass = null;
            this.reason = null;
        }

        NodeDraft(TrafficClass leafClass, String reason) {
            this.feature = -1;
            this.threshold = 0.0;
            this.left = null;
            this.right = null;
            this.leafClass = leafClass;
            this.reason = reason;
        }

        boolean isLeaf() {
            return feature < 0;
        }
    }

    private static NodeDraft pruneIdenticalLeaves(NodeDraft node) {
        if (node.isLeaf()) return node;
        NodeDraft l = pruneIdenticalLeaves(node.left);
        NodeDraft r = pruneIdenticalLeaves(node.right);
        if (l.isLeaf() && r.isLeaf() && l.leafClass == r.leafClass) {
            return new NodeDraft(l.leafClass, l.reason);
        }
        return new NodeDraft(node.feature, node.threshold, l, r);
    }

    private static int emitDraft(NodeDraft node, DecisionTree.Builder builder) {
        if (node.isLeaf()) {
            return builder.addLeaf(node.leafClass, node.reason);
        }
        int id = builder.addSplit(node.feature, node.threshold);
        int l = emitDraft(node.left, builder);
        int r = emitDraft(node.right, builder);
        builder.link(id, l, r);
        return id;
    }

    private NodeDraft buildDraft(List<TrafficDatasetGenerator.Sample> data,
                               int[] indices,
                               int start,
                               int end,
                               int depth,
                               String reasonHint) {
        int n = end - start;
        double[] classW = new double[TrafficClass.values().length];
        double totalW = 0.0;
        for (int i = start; i < end; i++) {
            int ord = data.get(indices[i]).label().ordinal();
            double w = classWeights[ord];
            classW[ord] += w;
            totalW += w;
        }

        TrafficClass majority = argMaxClass(classW);
        double parentGini = gini(classW, totalW);

        if (depth >= maxDepth || n < minSamplesLeaf * 2 || parentGini <= 1e-6) {
            return new NodeDraft(majority, reasonHint + " (n=" + n + ")");
        }

        int bestFeature = -1;
        double bestThreshold = 0.0;
        double bestGain = 0.0;

        double[] leftW = new double[classW.length];
        double[] rightW = new double[classW.length];

        Integer[] box = new Integer[n];
        for (int f = 0; f < TrafficFeatures.COUNT; f++) {
            final int feat = f;
            for (int i = 0; i < n; i++) box[i] = indices[start + i];
            Arrays.sort(box, (a, b) -> Double.compare(data.get(a).features()[feat], data.get(b).features()[feat]));

            Arrays.fill(leftW, 0.0);
            System.arraycopy(classW, 0, rightW, 0, classW.length);
            double lTotal = 0.0;
            double rTotal = totalW;

            for (int i = 0; i < n - 1; i++) {
                int idx = box[i];
                int ord = data.get(idx).label().ordinal();
                double w = classWeights[ord];
                leftW[ord] += w;
                rightW[ord] -= w;
                lTotal += w;
                rTotal -= w;

                double vCurr = data.get(idx).features()[feat];
                double vNext = data.get(box[i + 1]).features()[feat];
                if (vNext - vCurr <= 1e-9) continue;

                int leftCount = i + 1;
                int rightCount = n - leftCount;
                if (leftCount < minSamplesLeaf || rightCount < minSamplesLeaf) continue;

                double weightedChildGini = (lTotal / totalW) * gini(leftW, lTotal)
                        + (rTotal / totalW) * gini(rightW, rTotal);
                double gain = parentGini - weightedChildGini;
                if (gain > bestGain) {
                    bestGain = gain;
                    bestFeature = feat;
                    bestThreshold = 0.5 * (vCurr + vNext);
                }
            }
        }

        if (bestFeature < 0 || bestGain < minImpurityDecrease) {
            return new NodeDraft(majority, reasonHint + " (n=" + n + ")");
        }

        int lo = start;
        int hi = end - 1;
        while (lo <= hi) {
            if (data.get(indices[lo]).features()[bestFeature] <= bestThreshold) {
                lo++;
            } else {
                int tmp = indices[lo];
                indices[lo] = indices[hi];
                indices[hi] = tmp;
                hi--;
            }
        }
        int bestSplitPos = lo;

        if (bestSplitPos - start < minSamplesLeaf || end - bestSplitPos < minSamplesLeaf) {
            return new NodeDraft(majority, reasonHint + " (n=" + n + ")");
        }

        String fname = TrafficFeatures.featureName(bestFeature);
        String thStr = String.format(Locale.ROOT, "%.3f", bestThreshold);
        NodeDraft left = buildDraft(data, indices, start, bestSplitPos, depth + 1, fname + "<=" + thStr);
        NodeDraft right = buildDraft(data, indices, bestSplitPos, end, depth + 1, fname + ">" + thStr);
        return new NodeDraft(bestFeature, bestThreshold, left, right);
    }

    public static Metrics evaluate(DecisionTree tree, List<TrafficDatasetGenerator.Sample> testSet) {
        Map<TrafficClass, Integer> totals = new EnumMap<>(TrafficClass.class);
        Map<TrafficClass, Integer> correct = new EnumMap<>(TrafficClass.class);
        Map<TrafficClass, Integer> fps = new EnumMap<>(TrafficClass.class);

        int totalCorrect = 0;
        int benignTotal = 0;
        int benignFalsePos = 0;
        int attackTotal = 0;
        int attackDetected = 0;

        for (TrafficDatasetGenerator.Sample s : testSet) {
            TrafficClass actual = s.label();
            TrafficClass pred = tree.classify(s.features());

            totals.merge(actual, 1, Integer::sum);
            if (pred == actual) {
                correct.merge(actual, 1, Integer::sum);
                totalCorrect++;
            }
            if (actual.isBenign()) {
                benignTotal++;
                if (!pred.isBenign()) {
                    benignFalsePos++;
                    fps.merge(actual, 1, Integer::sum);
                }
            } else {
                attackTotal++;
                if (!pred.isBenign()) {
                    attackDetected++;
                }
            }
        }

        return new Metrics(
                testSet.size(),
                testSet.isEmpty() ? 0.0 : (double) totalCorrect / testSet.size(),
                benignTotal == 0 ? 0.0 : (double) benignFalsePos / benignTotal,
                attackTotal == 0 ? 0.0 : (double) attackDetected / attackTotal,
                totals,
                correct,
                fps
        );
    }

    public static String emitJavaBuilderCode(DecisionTree tree) {
        // Parse readable structure via reflection-free recursive inspection of toReadableString or
        // direct node dump: let's add a helper on DecisionTree? Keeping it simple via DecisionTree.toReadableString()
        return tree.toReadableString();
    }

    private static double gini(double[] weights, double total) {
        if (total <= 0.0) return 0.0;
        double sumSq = 0.0;
        for (double w : weights) {
            double p = w / total;
            sumSq += p * p;
        }
        return 1.0 - sumSq;
    }

    private static TrafficClass argMaxClass(double[] weights) {
        int best = 0;
        for (int i = 1; i < weights.length; i++) {
            if (weights[i] > weights[best]) {
                best = i;
            }
        }
        return TrafficClass.values()[best];
    }

    public static void main(String[] args) {
        List<TrafficDatasetGenerator.Sample> all = new ArrayList<>(TrafficDatasetGenerator.generate(2026L, 450));
        Collections.shuffle(all, new Random(99L));

        int split = (int) (all.size() * 0.70);
        List<TrafficDatasetGenerator.Sample> train = all.subList(0, split);
        List<TrafficDatasetGenerator.Sample> test = all.subList(split, all.size());

        CartTrainer trainer = new CartTrainer(7, 15, 1e-4);
        DecisionTree tree = trainer.train(train);
        Metrics metrics = evaluate(tree, test);

        System.out.println("=== CART Training Results ===");
        System.out.printf(Locale.ROOT, "Train size: %d | Test size: %d | Nodes: %d%n",
                train.size(), test.size(), tree.nodeCount());
        System.out.printf(Locale.ROOT, "Overall exact accuracy: %.2f%%%n", metrics.overallAccuracy() * 100.0);
        System.out.printf(Locale.ROOT, "Benign False Positive Rate (FPR): %.3f%%%n", metrics.benignFalsePositiveRate() * 100.0);
        System.out.printf(Locale.ROOT, "Attack Detection Rate (TPR): %.2f%%%n", metrics.attackDetectionRate() * 100.0);
        System.out.println("Per-class breakdown:");
        for (TrafficClass tc : TrafficClass.values()) {
            int tot = metrics.classTotals().getOrDefault(tc, 0);
            int cor = metrics.classCorrect().getOrDefault(tc, 0);
            int fp = metrics.benignFalsePositives().getOrDefault(tc, 0);
            System.out.printf(Locale.ROOT, "  %-24s total=%-6d exact=%-6d fp=%d%n", tc.name(), tot, cor, fp);
        }
        System.out.println("\n=== Learned Tree ===");
        System.out.println(tree.toReadableString());
        System.out.println("\n=== Java Builder ===");
        System.out.println(tree.toJavaBuilderCode());
    }
}

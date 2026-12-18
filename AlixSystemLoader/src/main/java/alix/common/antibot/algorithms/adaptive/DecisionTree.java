package alix.common.antibot.algorithms.adaptive;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Compact array-backed binary decision tree for fast, allocation-free packet/connection classification.
 * Internal nodes satisfy: {@code features[featureIdx] <= threshold -> leftChild, else rightChild}.
 */
public final class DecisionTree {

    public record Classification(TrafficClass trafficClass, int leafNodeId, String reason) {
    }

    private final int[] featureIdx;
    private final double[] threshold;
    private final int[] leftChild;
    private final int[] rightChild;
    private final TrafficClass[] leafClass;
    private final String[] leafReason;

    DecisionTree(int[] featureIdx,
                 double[] threshold,
                 int[] leftChild,
                 int[] rightChild,
                 TrafficClass[] leafClass,
                 String[] leafReason) {
        this.featureIdx = featureIdx;
        this.threshold = threshold;
        this.leftChild = leftChild;
        this.rightChild = rightChild;
        this.leafClass = leafClass;
        this.leafReason = leafReason;
    }

    public TrafficClass classify(double[] features) {
        int node = 0;
        while (featureIdx[node] >= 0) {
            int f = featureIdx[node];
            node = features[f] <= threshold[node] ? leftChild[node] : rightChild[node];
        }
        return leafClass[node];
    }

    public Classification classifyDetailed(double[] features) {
        int node = 0;
        while (featureIdx[node] >= 0) {
            int f = featureIdx[node];
            node = features[f] <= threshold[node] ? leftChild[node] : rightChild[node];
        }
        return new Classification(leafClass[node], node, leafReason[node]);
    }

    public int nodeCount() {
        return featureIdx.length;
    }

    public String toReadableString() {
        StringBuilder sb = new StringBuilder();
        appendNode(sb, 0, 0);
        return sb.toString();
    }

    public String toJavaBuilderCode() {
        StringBuilder sb = new StringBuilder();
        sb.append("DecisionTree.Builder b = DecisionTree.builder();\n");
        emitJavaNode(sb, 0);
        sb.append("return b.build();");
        return sb.toString();
    }

    private String emitJavaNode(StringBuilder sb, int node) {
        int f = featureIdx[node];
        String var = "n" + node;
        if (f < 0) {
            sb.append("int ").append(var)
                    .append(" = b.addLeaf(TrafficClass.").append(leafClass[node].name())
                    .append(", \"").append(leafReason[node].replace("\"", "\\\"")).append("\");\n");
            return var;
        }
        // Emit split BEFORE children so root stays at node index 0.
        sb.append("int ").append(var)
                .append(" = b.addSplit(TrafficFeatures.").append(TrafficFeatures.featureName(f).toUpperCase(Locale.ROOT))
                .append(", ").append(String.format(Locale.ROOT, "%.4f", threshold[node])).append(");\n");
        String leftVar = emitJavaNode(sb, leftChild[node]);
        String rightVar = emitJavaNode(sb, rightChild[node]);
        sb.append("b.link(").append(var).append(", ").append(leftVar).append(", ").append(rightVar).append(");\n");
        return var;
    }

    private void appendNode(StringBuilder sb, int node, int depth) {
        String indent = "  ".repeat(depth);
        int f = featureIdx[node];
        if (f < 0) {
            sb.append(indent)
                    .append("-> ")
                    .append(leafClass[node].name())
                    .append(" (node=")
                    .append(node)
                    .append(", ")
                    .append(leafReason[node])
                    .append(")\n");
            return;
        }
        String name = TrafficFeatures.featureName(f);
        String th = String.format(Locale.ROOT, "%.4f", threshold[node]);
        sb.append(indent).append("if ").append(name).append(" <= ").append(th).append(":\n");
        appendNode(sb, leftChild[node], depth + 1);
        sb.append(indent).append("else (").append(name).append(" > ").append(th).append("):\n");
        appendNode(sb, rightChild[node], depth + 1);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private final List<Integer> featureIdx = new ArrayList<>();
        private final List<Double> threshold = new ArrayList<>();
        private final List<Integer> leftChild = new ArrayList<>();
        private final List<Integer> rightChild = new ArrayList<>();
        private final List<TrafficClass> leafClass = new ArrayList<>();
        private final List<String> leafReason = new ArrayList<>();

        public int addSplit(int feature, double splitThreshold) {
            int id = featureIdx.size();
            featureIdx.add(feature);
            threshold.add(splitThreshold);
            leftChild.add(-1);
            rightChild.add(-1);
            leafClass.add(null);
            leafReason.add(null);
            return id;
        }

        public void link(int parentId, int leftId, int rightId) {
            leftChild.set(parentId, leftId);
            rightChild.set(parentId, rightId);
        }

        public int addLeaf(TrafficClass clazz, String reason) {
            int id = featureIdx.size();
            featureIdx.add(-1);
            threshold.add(0.0);
            leftChild.add(-1);
            rightChild.add(-1);
            leafClass.add(clazz);
            leafReason.add(reason);
            return id;
        }

        public DecisionTree build() {
            int n = featureIdx.size();
            int[] f = new int[n];
            double[] t = new double[n];
            int[] l = new int[n];
            int[] r = new int[n];
            TrafficClass[] c = new TrafficClass[n];
            String[] rs = new String[n];
            for (int i = 0; i < n; i++) {
                f[i] = featureIdx.get(i);
                t[i] = threshold.get(i);
                l[i] = leftChild.get(i);
                r[i] = rightChild.get(i);
                c[i] = leafClass.get(i);
                rs[i] = leafReason.get(i);
                if (f[i] >= 0 && (l[i] < 0 || r[i] < 0 || l[i] >= n || r[i] >= n)) {
                    throw new IllegalStateException("Unlinked split node " + i);
                }
                if (f[i] < 0 && c[i] == null) {
                    throw new IllegalStateException("Missing leaf class at node " + i);
                }
            }
            return new DecisionTree(f, t, l, r, c, rs);
        }
    }
}

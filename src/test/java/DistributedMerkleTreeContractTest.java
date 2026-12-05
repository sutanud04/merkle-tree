import com.innovation.merkle.DistributedMerkleTree;
import com.innovation.merkle.MemoryBasedMerkleTree;
import com.innovation.merkle.MerkleParticipant;
import com.innovation.merkle.MerkleTree;
import com.innovation.model.MerkleNode;
import com.innovation.model.MerkleTreeException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DistributedMerkleTreeContractTest {
    private static final String LOOPBACK = "127.0.0.1";
    private static MerkleParticipant first;
    private static MerkleParticipant second;

    @BeforeAll
    static void startParticipants() throws IOException {
        first = MerkleParticipant.start(LOOPBACK, 0);
        second = MerkleParticipant.start(LOOPBACK, 0);
    }

    @AfterAll
    static void stopParticipants() {
        try {
            if (second != null) {
                second.close();
            }
        } finally {
            if (first != null) {
                first.close();
            }
        }
    }

    @Test
    void bothLoopbackParticipantsReportLeafWorkForOneConstruction() throws MerkleTreeException {
        List<String> keys = Arrays.asList("z", "b", "q", "b", "c", "a", "m", "d", "e");
        DistributedMerkleTree<String> result = distributed(keys);
        UUID constructionId = result.getConstructionId();
        assertNotNull(constructionId);

        List<Integer> firstCompleted = MerkleParticipant.completedLeafIndices(
                LOOPBACK, first.getPort(), constructionId);
        List<Integer> secondCompleted = MerkleParticipant.completedLeafIndices(
                LOOPBACK, second.getPort(), constructionId);
        assertNotNull(firstCompleted, "first participant's report");
        assertNotNull(secondCompleted, "second participant's report");
        assertFalse(firstCompleted.isEmpty(), "first participant must contribute leaves");
        assertFalse(secondCompleted.isEmpty(), "second participant must contribute leaves");
        Set<Integer> completed = new HashSet<>(firstCompleted);
        completed.addAll(secondCompleted);
        assertEquals(new HashSet<>(Arrays.asList(0, 1, 2, 3, 4, 5, 6, 7, 8)), completed);

        MerkleTree<String> tree = result;
        assertNodes(memory(keys).getNode(), tree.getNode(), "root");
    }

    @Test
    void builderSortsEachSupportedKeyTypeInTheCallersList() throws MerkleTreeException {
        assertOrdering(Arrays.asList("pear", "apple", "banana"), Arrays.asList("apple", "banana", "pear"));
        assertOrdering(Arrays.asList((short) 9, (short) -3, (short) 4),
                Arrays.asList((short) -3, (short) 4, (short) 9));
        assertOrdering(Arrays.asList(true, false, true), Arrays.asList(false, true, true));
        assertOrdering(Arrays.asList('z', 'A', 'm'), Arrays.asList('A', 'm', 'z'));
        assertOrdering(Arrays.asList(42, -6, 10), Arrays.asList(-6, 10, 42));
        assertOrdering(Arrays.asList(4_000_000_000L, 0L, -7L), Arrays.asList(-7L, 0L, 4_000_000_000L));
        BigDecimal high = new BigDecimal("10.00");
        BigDecimal low = new BigDecimal("-3.25");
        BigDecimal middle = new BigDecimal("2.50");
        assertOrdering(Arrays.asList(high, low, middle), Arrays.asList(low, middle, high));
        assertOrdering(Arrays.asList(4.5, -2.25, 0.125), Arrays.asList(-2.25, 0.125, 4.5));
    }

    @Test
    void reverseComparatorDoesNotOverrideNaturalOrdering() throws MerkleTreeException {
        List<Integer> keys = new ArrayList<>(Arrays.asList(3, 1, 2));
        MerkleTree<Integer> result = builder(keys).comparator(Comparator.reverseOrder()).build();
        List<Integer> natural = Arrays.asList(1, 2, 3);
        assertEquals(natural, keys);
        assertNodes(memory(natural).getNode(), result.getNode(), "root");
    }

    @Test
    void builderRejectsEmptyInputAndUnsupportedKeysEvenWithAComparator() {
        assertThrows(MerkleTreeException.class,
                () -> builder(new ArrayList<String>()).build());
        assertThrows(MerkleTreeException.class,
                () -> builder(new ArrayList<>(Arrays.asList(CustomKey.SECOND, CustomKey.FIRST))).build());
        assertThrows(MerkleTreeException.class,
                () -> builder(new ArrayList<>(Arrays.asList(CustomKey.SECOND, CustomKey.FIRST)))
                        .comparator(Comparator.reverseOrder()).build());
    }

    @Test
    void nodesMatchTheReferenceForSingletonEvenOddAndDuplicateInputs() throws MerkleTreeException {
        List<List<String>> fixtures = Arrays.asList(
                Collections.singletonList("solo"),
                Arrays.asList("d", "a", "c", "b"),
                Arrays.asList("e", "d", "a", "c", "b"),
                Arrays.asList("z", "b", "b", "b", "a"));
        for (List<String> keys : fixtures) {
            assertNodes(memory(keys).getNode(), distributed(keys).getNode(), "root for " + keys);
        }
    }

    @Test
    void identicalComparesMatchingAndChangedKeysInBothDirections() throws MerkleTreeException {
        List<String> keys = Arrays.asList("c", "a", "b");
        List<String> reordered = Arrays.asList("b", "c", "a");
        List<String> changed = Arrays.asList("c", "a", "x");
        MerkleTree<String> distributed = distributed(keys);
        MerkleTree<String> matchingDistributed = distributed(reordered);
        MerkleTree<String> changedDistributed = distributed(changed);
        MerkleTree<?> matchingMemory = memory(reordered);
        MerkleTree<?> changedMemory = memory(changed);

        assertTrue(distributed.isIdentical(matchingMemory));
        assertTrue(matchingMemory.isIdentical(distributed));
        assertTrue(distributed.isIdentical(matchingDistributed));
        assertTrue(matchingDistributed.isIdentical(distributed));
        assertFalse(distributed.isIdentical(changedMemory));
        assertFalse(changedMemory.isIdentical(distributed));
        assertFalse(distributed.isIdentical(changedDistributed));
        assertFalse(changedDistributed.isIdentical(distributed));
    }

    @Test
    void identicalChecksDescendantBytesAndChildPositionsEvenWhenRootBytesMatch() throws MerkleTreeException {
        List<String> keys = Arrays.asList("d", "c", "a", "b");
        MerkleTree<String> distributed = distributed(keys);
        MerkleNode good = memory(keys).getNode();
        MerkleNode left = good.getLeftChild();
        MerkleNode right = good.getRightChild();
        MerkleNode leaf = right.getRightChild();
        byte[] changedBytes = leaf.getValue().clone();
        changedBytes[0] ^= 1;
        MerkleNode changedLeaf = new MerkleNode().buildNode(changedBytes, null, null);
        MerkleNode changedRight = new MerkleNode().buildNode(
                right.getValue().clone(), right.getLeftChild(), changedLeaf);
        MerkleNode incompleteRight = new MerkleNode().buildNode(
                right.getValue().clone(), right.getLeftChild(), null);

        assertTrue(distributed.isIdentical(rootFixture(good.getValue(), left, right)));
        assertFalse(distributed.isIdentical(rootFixture(good.getValue(), left, changedRight)), "changed leaf");
        assertFalse(distributed.isIdentical(rootFixture(good.getValue(), left, incompleteRight)), "missing leaf");
        assertFalse(distributed.isIdentical(rootFixture(good.getValue(), right, left)), "swapped children");
    }

    @Test
    void reconstructPreservesSuppliedOrderAndLeavesTheStoredRootUnchanged() throws MerkleTreeException {
        List<String> original = Arrays.asList("k", "a", "m");
        MerkleTree<String> distributed = distributed(original);
        MemoryBasedMerkleTree<?> reference = memory(original);
        MerkleNode originalRoot = reference.getNode();
        List<String> supplied = Arrays.asList("z", "y", "b", "x", "a");
        List<String> input = new ArrayList<>(supplied);

        assertNodes(reference.reconstruct(new ArrayList<>(supplied)), distributed.reconstruct(input), "reconstructed root");
        assertEquals(supplied, input, "reconstruction must not sort the caller's list");
        assertNodes(originalRoot, distributed.getNode(), "stored root after reconstruction");

        assertNull(distributed.reconstruct(new ArrayList<>()));
        assertNodes(originalRoot, distributed.getNode(), "stored root after empty reconstruction");
    }

    @Test
    @ResourceLock(Resources.SYSTEM_OUT)
    void prettyPrintMatchesTheStoredAsymmetricTreeBeforeAndAfterReconstruction() throws Exception {
        List<String> original = Arrays.asList("e", "d", "a", "c", "b");
        MerkleTree<String> distributed = distributed(original);
        MemoryBasedMerkleTree<?> reference = memory(original);
        String referenceBefore = printedTree(reference);
        String distributedBefore = printedTree(distributed);
        assertFalse(referenceBefore.trim().isEmpty());
        assertEquals(referenceBefore, distributedBefore);

        reference.reconstruct(new ArrayList<>(Arrays.asList("y", "x")));
        distributed.reconstruct(new ArrayList<>(Arrays.asList("y", "x")));
        String referenceAfter = printedTree(reference);
        assertEquals(referenceBefore, referenceAfter);
        assertEquals(referenceAfter, printedTree(distributed));
    }

    private static <T> void assertOrdering(List<T> unsorted, List<T> expected) throws MerkleTreeException {
        List<T> callerList = new ArrayList<>(unsorted);
        MerkleTree<T> tree = builder(callerList).build();
        assertEquals(expected, callerList, "natural order for " + unsorted.get(0).getClass().getSimpleName());
        assertNodes(memory(expected).getNode(), tree.getNode(), "root for " + expected);
    }

    private static <T> DistributedMerkleTree.Builder<T> builder(List<T> keys) {
        return DistributedMerkleTree.Builder.<T>create().keySpaces(keys)
                .participant(LOOPBACK, first.getPort())
                .participant(LOOPBACK, second.getPort());
    }

    private static <T> DistributedMerkleTree<T> distributed(List<T> keys) throws MerkleTreeException {
        return builder(new ArrayList<>(keys)).build();
    }

    private static MemoryBasedMerkleTree<?> memory(List<?> keys) throws MerkleTreeException {
        return MemoryBasedMerkleTree.Builder.create().keySpaces(new ArrayList<>(keys)).build();
    }

    private static void assertNodes(MerkleNode expected, MerkleNode actual, String path) {
        if (expected == null) {
            assertNull(actual, path);
            return;
        }
        assertNotNull(actual, path);
        assertArrayEquals(expected.getValue(), actual.getValue(), path + " fingerprint");
        assertNodes(expected.getLeftChild(), actual.getLeftChild(), path + ".left");
        assertNodes(expected.getRightChild(), actual.getRightChild(), path + ".right");
    }

    private static MerkleTree<String> rootFixture(byte[] rootBytes, MerkleNode left, MerkleNode right) {
        MerkleNode root = new MerkleNode().buildNode(rootBytes.clone(), left, right);
        return new MerkleTree<String>() {
            @Override
            public MerkleNode getNode() {
                return root;
            }

            @Override
            public boolean isIdentical(MerkleTree tree) {
                throw new UnsupportedOperationException("root-only fixture");
            }

            @Override
            public MerkleNode reconstruct(List<String> keys) {
                throw new UnsupportedOperationException("root-only fixture");
            }

            @Override
            public void prettyPrintTree() {
                throw new UnsupportedOperationException("root-only fixture");
            }
        };
    }

    private static String printedTree(MerkleTree<?> tree) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream previous = System.out;
        try (PrintStream capture = new PrintStream(bytes, true, "UTF-8")) {
            System.setOut(capture);
            try {
                tree.prettyPrintTree();
                capture.flush();
            } finally {
                System.setOut(previous);
            }
        }
        // The reference prints byte-array identities, which differ across tree instances.
        return bytes.toString("UTF-8").replaceAll("\\[B@[0-9a-fA-F]+(?=\\R|\\z)", "[B@<identity>");
    }

    private enum CustomKey { FIRST, SECOND }
}

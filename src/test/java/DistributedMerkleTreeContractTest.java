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
import java.io.ObjectOutputStream;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DistributedMerkleTreeContractTest {
    private static final String LOOPBACK = "127.0.0.1";
    private static MerkleParticipant first;
    private static MerkleParticipant second;

    @BeforeAll
    static void startParticipants() throws Exception {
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
    void sortsAllSupportedKeyTypesInPlace() {
        assertAll(
                () -> assertNaturalOrder(Arrays.asList("z", "A", "a"), Arrays.asList("A", "a", "z"),
                        Comparator.reverseOrder()),
                () -> assertNaturalOrder(Arrays.asList((short) 10, (short) 2, (short) -1),
                        Arrays.asList((short) -1, (short) 2, (short) 10), null),
                () -> assertNaturalOrder(Arrays.asList(true, false, true), Arrays.asList(false, true, true), null),
                () -> assertNaturalOrder(Arrays.asList('z', 'A', 'a'), Arrays.asList('A', 'a', 'z'), null),
                () -> assertNaturalOrder(Arrays.asList(10, -1, 2), Arrays.asList(-1, 2, 10), null),
                () -> assertNaturalOrder(Arrays.asList(4_000_000_000L, 10L, -2L),
                        Arrays.asList(-2L, 10L, 4_000_000_000L), null),
                () -> assertNaturalOrder(Arrays.asList(new BigDecimal("10.00"), new BigDecimal("2.0"),
                                new BigDecimal("-0.1")),
                        Arrays.asList(new BigDecimal("-0.1"), new BigDecimal("2.0"), new BigDecimal("10.00")), null),
                () -> assertNaturalOrder(Arrays.asList(10.0, 2.5, -1.0), Arrays.asList(-1.0, 2.5, 10.0), null));
    }

    @Test
    void rejectsEmptyInputAndUnsupportedKeysEvenWithComparator() {
        assertThrows(MerkleTreeException.class,
                () -> builder(new ArrayList<String>()).build());
        assertThrows(MerkleTreeException.class,
                () -> builder(new ArrayList<>(Arrays.asList(CustomKey.SECOND, CustomKey.FIRST))).build());
        assertThrows(MerkleTreeException.class,
                () -> builder(new ArrayList<>(Arrays.asList(CustomKey.SECOND, CustomKey.FIRST)))
                        .comparator(Comparator.naturalOrder()).build());
    }

    @Test
    void matchesEveryNodeForSingletonEvenOddAndDuplicateInputs() {
        assertAll(
                () -> assertConstruction(Collections.singletonList("only")),
                () -> assertConstruction(Arrays.asList("d", "b", "a", "c")),
                () -> assertConstruction(Arrays.asList("e", "c", "a", "d", "b")),
                () -> assertConstruction(Arrays.asList("z", "a", "a", "b", "a")));
    }

    @Test
    void fingerprintsUseJavaSerializationAndOrderedChildDigests() throws Exception {
        MerkleNode root = distributed(Arrays.asList("z", "a", "a")).getNode();
        byte[] a = leafHash("a");
        byte[] z = leafHash("z");
        byte[] right = parentHash(a, z);
        assertNodes(new MerkleNode().buildNode(parentHash(a, right),
                new MerkleNode().buildNode(a, null, null),
                new MerkleNode().buildNode(right, new MerkleNode().buildNode(a, null, null),
                        new MerkleNode().buildNode(z, null, null))), root);
    }

    @Test
    void comparesMatchingAndDifferentTreesInBothDirections() throws Exception {
        List<String> keys = Arrays.asList("d", "c", "a", "b");
        List<String> reordered = Arrays.asList("b", "a", "d", "c");
        List<String> changed = Arrays.asList("d", "x", "a", "b");
        MerkleTree<String> distributed = distributed(keys);
        MerkleTree<String> matchingDistributed = distributed(reordered);
        MerkleTree<String> changedDistributed = distributed(changed);
        MerkleTree<String> memory = reference(reordered);
        MerkleTree<String> changedMemory = reference(changed);

        assertAll(
                () -> assertTrue(distributed.isIdentical(memory), "distributed to matching memory"),
                () -> assertTrue(memory.isIdentical(distributed), "memory to matching distributed"),
                () -> assertTrue(distributed.isIdentical(matchingDistributed), "matching distributed trees"),
                () -> assertTrue(matchingDistributed.isIdentical(distributed), "matching distributed trees reversed"),
                () -> assertFalse(distributed.isIdentical(changedMemory), "distributed to changed memory"),
                () -> assertFalse(changedMemory.isIdentical(distributed), "changed memory to distributed"),
                () -> assertFalse(distributed.isIdentical(changedDistributed), "changed distributed tree"),
                () -> assertFalse(changedDistributed.isIdentical(distributed), "changed distributed tree reversed"));
    }

    @Test
    void matchingRootBytesDoNotHideChangedMissingOrSwappedDescendants() throws Exception {
        List<String> keys = Arrays.asList("d", "c", "a", "b");
        MerkleTree<String> distributed = distributed(keys);
        MerkleNode root = reference(keys).getNode();
        MerkleNode left = root.getLeftChild();
        MerkleNode right = root.getRightChild();
        byte[] changedBytes = right.getLeftChild().getValue().clone();
        changedBytes[0] ^= 1;
        MerkleNode changedRight = new MerkleNode().buildNode(right.getValue(),
                new MerkleNode().buildNode(changedBytes, null, null), right.getRightChild());
        MerkleNode missingRightGrandchild = new MerkleNode().buildNode(right.getValue(), null, right.getRightChild());

        assertTrue(distributed.isIdentical(treeView(root)), "equal nodes from another MerkleTree implementation");
        assertAll(
                () -> assertFalse(distributed.isIdentical(treeView(
                        new MerkleNode().buildNode(root.getValue(), left, changedRight))), "changed grandchild bytes"),
                () -> assertFalse(distributed.isIdentical(treeView(
                        new MerkleNode().buildNode(root.getValue(), left, missingRightGrandchild))), "missing grandchild"),
                () -> assertFalse(distributed.isIdentical(treeView(
                        new MerkleNode().buildNode(root.getValue(), right, left))), "swapped child positions"));
    }

    @Test
    void reconstructPreservesInputOrderAndStoredRoot() throws Exception {
        List<String> keys = Arrays.asList("d", "a", "b");
        MerkleTree<String> distributed = distributed(keys);
        MerkleTree<String> memory = reference(keys);
        MerkleNode original = distributed.getNode();
        List<String> suppliedOrder = Arrays.asList("z", "m", "x", "a", "m");
        List<String> input = new ArrayList<>(suppliedOrder);
        MerkleNode expected = memory.reconstruct(new ArrayList<>(suppliedOrder));

        assertNodes(expected, distributed.reconstruct(input));
        assertEquals(suppliedOrder, input, "reconstruction must not sort or otherwise mutate the input");
        assertSame(original, distributed.getNode(), "reconstruction must not replace the stored root");
        assertNodes(memory.getNode(), distributed.getNode());

        assertNull(distributed.reconstruct(new ArrayList<>()));
        assertSame(original, distributed.getNode(), "empty reconstruction must not replace the stored root");
        assertNodes(memory.getNode(), distributed.getNode());
    }

    @Test
    @ResourceLock(Resources.SYSTEM_OUT)
    void printsLikeMemoryBeforeAndAfterReconstruction() throws Exception {
        List<String> keys = Arrays.asList("e", "a", "d", "b", "c");
        MerkleTree<String> distributed = distributed(keys);
        MerkleTree<String> memory = reference(keys);
        String before = printedTree(memory);
        assertFalse(before.trim().isEmpty(), "the reference must print a tree");
        assertEquals(before, printedTree(distributed));

        List<String> replacement = Arrays.asList("z", "y");
        memory.reconstruct(new ArrayList<>(replacement));
        distributed.reconstruct(new ArrayList<>(replacement));
        String after = printedTree(memory);
        assertEquals(before, after);
        assertEquals(after, printedTree(distributed));
    }

    private static <T> void assertNaturalOrder(List<T> keys, List<T> expected, Comparator<T> comparator)
            throws MerkleTreeException {
        List<T> callerList = new ArrayList<>(keys);
        DistributedMerkleTree.Builder<T> builder = builder(callerList);
        if (comparator != null) {
            builder.comparator(comparator);
        }
        MerkleTree<T> tree = builder.build();
        assertEquals(expected, callerList, "in-place ordering for " + keys.get(0).getClass().getSimpleName());
        assertNodes(reference(keys).getNode(), tree.getNode());
    }

    private static void assertConstruction(List<String> keys) throws MerkleTreeException {
        assertNodes(reference(keys).getNode(), distributed(keys).getNode());
    }

    private static <T> DistributedMerkleTree.Builder<T> builder(List<T> keys) {
        return DistributedMerkleTree.Builder.<T>create().keySpaces(keys)
                .participant(LOOPBACK, first.getPort())
                .participant(LOOPBACK, second.getPort());
    }

    private static <T> MerkleTree<T> distributed(List<T> keys) throws MerkleTreeException {
        return builder(new ArrayList<>(keys)).build();
    }

    @SuppressWarnings("unchecked")
    static <T> MerkleTree<T> reference(List<T> keys) throws MerkleTreeException {
        MemoryBasedMerkleTree.Builder<T> builder = MemoryBasedMerkleTree.Builder.create();
        return builder.keySpaces(new ArrayList<>(keys)).build();
    }

    static void assertNodes(MerkleNode expected, MerkleNode actual) {
        assertNotNull(expected, "reference root");
        assertNodes(expected, actual, "root");
    }

    private static void assertNodes(MerkleNode expected, MerkleNode actual, String path) {
        if (expected == null) {
            assertNull(actual, "unexpected node at " + path);
            return;
        }
        assertNotNull(actual, "missing node at " + path);
        assertNotNull(actual.getValue(), "missing fingerprint at " + path);
        assertArrayEquals(expected.getValue(), actual.getValue(), "fingerprint at " + path);
        assertNodes(expected.getLeftChild(), actual.getLeftChild(), path + ".left");
        assertNodes(expected.getRightChild(), actual.getRightChild(), path + ".right");
    }

    private static <T> MerkleTree<T> treeView(MerkleNode node) {
        return new MerkleTree<T>() {
            @Override public MerkleNode getNode() { return node; }
            @Override public boolean isIdentical(MerkleTree tree) { throw new UnsupportedOperationException(); }
            @Override public MerkleNode reconstruct(List<T> keys) { throw new UnsupportedOperationException(); }
            @Override public void prettyPrintTree() { throw new UnsupportedOperationException(); }
        };
    }

    private static byte[] leafHash(String key) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream objects = new ObjectOutputStream(bytes)) {
            objects.writeObject(key);
        }
        return MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray());
    }

    private static byte[] parentHash(byte[] left, byte[] right) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        digest.update(left);
        return digest.digest(right);
    }

    private static String printedTree(MerkleTree<?> tree) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream previous = System.out;
        try (PrintStream capture = new PrintStream(bytes, true, StandardCharsets.UTF_8.name())) {
            System.setOut(capture);
            try {
                tree.prettyPrintTree();
            } finally {
                System.setOut(previous);
            }
        }
        // The in-memory printer renders byte[] identities, which differ between trees.
        return bytes.toString(StandardCharsets.UTF_8.name()).replaceAll("\\[B@[0-9a-f]+", "[B@<identity>");
    }

    private enum CustomKey { FIRST, SECOND }
}

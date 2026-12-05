import com.innovation.merkle.GrpcMerkleTree;
import com.innovation.merkle.GrpcMerkleWorker;
import com.innovation.merkle.MemoryBasedMerkleTree;
import com.innovation.merkle.MerkleTree;
import com.innovation.model.MerkleNode;
import com.innovation.model.MerkleTreeException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.io.Serializable;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

public class GrpcMerkleTreeContractTest {
    private static final String LOOPBACK = "127.0.0.1";
    private static final List<String> KEYS = Arrays.asList("quince", "fig", "plum", "fig", "apple", "pear", "lime");
    private static final List<String> RECONSTRUCTION = Arrays.asList("zebra", "ant", "yak", "ant", "bee");
    private static final List<Worker> workers = new ArrayList<>();

    @TempDir
    static Path temp;

    @BeforeAll
    static void startCluster() throws Exception {
        workers.add(Worker.start(temp.resolve("worker-a")));
        workers.add(Worker.start(temp.resolve("worker-b")));
    }

    @AfterAll
    static void stopCluster() throws InterruptedException {
        try {
            if (workers.size() > 1) {
                workers.get(1).close();
            }
        } finally {
            if (!workers.isEmpty()) {
                workers.get(0).close();
            }
        }
    }

    @Test
    void sortsAllSupportedTypesInTheCallersListAndRetainsDuplicates() throws Exception {
        checkOrdering(Arrays.asList("pear", "apple", "lime", "apple"),
                Arrays.asList("apple", "apple", "lime", "pear"));
        checkOrdering(Arrays.asList(30, -9, 2, 2), Arrays.asList(-9, 2, 2, 30));
        checkOrdering(Arrays.asList((short) 30, (short) -9, (short) 2, (short) 2),
                Arrays.asList((short) -9, (short) 2, (short) 2, (short) 30));
        checkOrdering(Arrays.asList(new BigDecimal("12.30"), new BigDecimal("2.00"),
                        new BigDecimal("-0.50"), new BigDecimal("2.00")),
                Arrays.asList(new BigDecimal("-0.50"), new BigDecimal("2.00"),
                        new BigDecimal("2.00"), new BigDecimal("12.30")));
        checkOrdering(Arrays.asList(5_000_000_000L, 2L, -7L, 2L),
                Arrays.asList(-7L, 2L, 2L, 5_000_000_000L));
        checkOrdering(Arrays.asList(2.5, -4.75, 0.25, 0.25), Arrays.asList(-4.75, 0.25, 0.25, 2.5));
        checkOrdering(Arrays.asList('z', 'a', 'G', 'a'), Arrays.asList('G', 'a', 'a', 'z'));
        checkOrdering(Arrays.asList(true, false, true, false), Arrays.asList(false, false, true, true));
    }

    @Test
    void comparatorDoesNotOverrideNaturalOrderForSupportedKeys() throws Exception {
        List<Integer> keys = new ArrayList<>(Arrays.asList(20, -2, 7, 7));
        MerkleTree<Integer> tree = GrpcMerkleTree.build(endpoints(), keys, Comparator.reverseOrder());
        assertEquals(Arrays.asList(-2, 7, 7, 20), keys);
        assertNodes(memory(keys).getNode(), tree.getNode(), "root");
    }

    @Test
    void rejectsEmptyInputAndUnsupportedFirstKeyEvenWithComparator() {
        assertThrows(MerkleTreeException.class,
                () -> GrpcMerkleTree.build(endpoints(), new ArrayList<String>()));
        List<CustomKey> customKeys = Arrays.asList(new CustomKey(2), new CustomKey(1));
        assertThrows(MerkleTreeException.class,
                () -> GrpcMerkleTree.build(endpoints(), new ArrayList<>(customKeys)));
        assertThrows(MerkleTreeException.class,
                () -> GrpcMerkleTree.build(endpoints(), new ArrayList<>(customKeys),
                        Comparator.comparingInt(key -> key.value)));
    }

    @Test
    void returnsEveryNodeForSingletonEvenAndOddTrees() throws Exception {
        for (List<Integer> keys : Arrays.asList(Collections.singletonList(42),
                Arrays.asList(8, 2, 2, 5), Arrays.asList(7, 1, 7, -2, 4))) {
            MerkleTree<Integer> expected = memory(keys);
            MerkleTree<Integer> actual = GrpcMerkleTree.build(endpoints(), new ArrayList<>(keys));
            assertNodes(expected.getNode(), actual.getNode(), "root for " + keys);
        }
    }

    @Test
    void reconstructionUsesSuppliedOrderAndNeverReplacesStoredNodes() throws Exception {
        MerkleTree<String> expected = memory(KEYS);
        MerkleTree<String> actual = GrpcMerkleTree.build(endpoints(), new ArrayList<>(KEYS));
        MerkleNode original = expected.getNode();
        assertNodes(original, actual.getNode(), "stored before reconstruction");
        assertNodes(expected.reconstruct(new ArrayList<>(RECONSTRUCTION)),
                actual.reconstruct(new ArrayList<>(RECONSTRUCTION)), "reconstructed");
        assertNodes(original, actual.getNode(), "stored after nonempty reconstruction");
        assertNull(actual.reconstruct(new ArrayList<>()));
        assertNodes(original, actual.getNode(), "stored after empty reconstruction");
    }

    @Test
    void comparesDistributedAndMemoryTreesInBothDirections() throws Exception {
        List<String> permuted = new ArrayList<>(KEYS);
        Collections.reverse(permuted);
        List<String> changed = new ArrayList<>(KEYS);
        changed.set(0, "orange");
        MerkleTree<String> distributed = GrpcMerkleTree.build(endpoints(), new ArrayList<>(KEYS));
        MerkleTree<String> distributedEqual = GrpcMerkleTree.build(endpoints(), permuted);
        MerkleTree<String> distributedChanged = GrpcMerkleTree.build(endpoints(), new ArrayList<>(changed));
        MerkleTree<String> inMemory = memory(KEYS);
        MerkleTree<String> memoryChanged = memory(changed);

        assertTrue(distributed.isIdentical(distributedEqual));
        assertTrue(distributedEqual.isIdentical(distributed));
        assertFalse(distributed.isIdentical(distributedChanged));
        assertFalse(distributedChanged.isIdentical(distributed));
        assertTrue(distributed.isIdentical(inMemory));
        assertTrue(inMemory.isIdentical(distributed));
        assertFalse(distributed.isIdentical(memoryChanged));
        assertFalse(memoryChanged.isIdentical(distributed));
    }

    @Test
    void equalRootBytesDoNotHideMissingChildrenOrChangedDescendants() throws Exception {
        MerkleTree<String> distributed = GrpcMerkleTree.build(endpoints(), new ArrayList<>(KEYS));
        MerkleTree<String> missingChild = memory(KEYS);
        MerkleNode missingRoot = missingChild.getNode();
        missingRoot.buildNode(missingRoot.getValue(), null, missingRoot.getRightChild());
        assertArrayEquals(distributed.getNode().getValue(), missingRoot.getValue());
        assertFalse(distributed.isIdentical(missingChild), "left child is missing");

        MerkleTree<String> changedDescendant = memory(KEYS);
        MerkleNode changedRoot = changedDescendant.getNode();
        MerkleNode leaf = changedRoot.getLeftChild().getLeftChild();
        byte[] changedDigest = leaf.getValue().clone();
        changedDigest[0] ^= 1;
        leaf.buildNode(changedDigest, leaf.getLeftChild(), leaf.getRightChild());
        assertArrayEquals(distributed.getNode().getValue(), changedRoot.getValue());
        assertFalse(distributed.isIdentical(changedDescendant), "a grandchild digest differs");
    }

    @Test
    void printsTheEntireStoredTreeAfterReconstructionWithDifferentKeys() throws Exception {
        MerkleTree<String> expected = memory(KEYS);
        MerkleTree<String> actual = GrpcMerkleTree.build(endpoints(), new ArrayList<>(KEYS));
        String original = printed(expected);
        expected.reconstruct(new ArrayList<>(RECONSTRUCTION));
        actual.reconstruct(new ArrayList<>(RECONSTRUCTION));
        assertEquals(original, printed(expected));
        assertEquals(original, printed(actual));
    }

    @Test
    void freshProcessReopensAfterCreatorHasExited() throws Exception {
        Path reference = temp.resolve("reopen-reference.txt");
        runClient("create", endpoints(), reference, temp.resolve("creator.log"));
        runClient("verify", endpoints(), reference, temp.resolve("fresh-client.log"));
    }

    @Test
    void buildsWithAnUnavailableEndpointWithoutCallerRetry() throws Exception {
        List<String> endpoints;
        try (Worker stopped = Worker.start(temp.resolve("build-target"))) {
            endpoints = Arrays.asList(stopped.endpoint(), workers.get(1).endpoint());
        }
        MerkleTree<String> tree = GrpcMerkleTree.build(endpoints, new ArrayList<>(KEYS));
        assertNodes(memory(KEYS).getNode(), tree.getNode(), "built with one worker down");
    }

    @Test
    void freshProcessReadsStoredTreeWithOneParticipantStopped() throws Exception {
        Path reference = temp.resolve("failover-reference.txt");
        List<String> endpoints;
        try (Worker stopped = Worker.start(temp.resolve("read-target"))) {
            endpoints = Arrays.asList(stopped.endpoint(), workers.get(1).endpoint());
            runClient("create", endpoints, reference, temp.resolve("failover-creator.log"));
        }
        runClient("verify", endpoints, reference, temp.resolve("failover-reader.log"));
    }

    public static void main(String[] args) throws Exception {
        List<String> endpoints = Arrays.asList(args[1], args[2]);
        Path reference = Paths.get(args[3]);
        if ("create".equals(args[0])) {
            GrpcMerkleTree<String> created = GrpcMerkleTree.build(endpoints, new ArrayList<>(KEYS));
            assertNodes(memory(KEYS).getNode(), created.getNode(), "created");
            String id = created.getTreeReference();
            assertNotNull(id);
            assertFalse(id.trim().isEmpty(), "tree reference is blank");
            Files.write(reference, id.getBytes(StandardCharsets.UTF_8));
        } else if ("verify".equals(args[0])) {
            String id = new String(Files.readAllBytes(reference), StandardCharsets.UTF_8);
            MerkleTree<String> opened = GrpcMerkleTree.open(endpoints, id);
            MerkleNode reopened = opened.getNode();
            MerkleTree<String> expected = memory(KEYS);
            assertNodes(expected.getNode(), reopened, "reopened");
            assertTrue(opened.isIdentical(expected));
            assertTrue(expected.isIdentical(opened));
            assertNodes(expected.reconstruct(new ArrayList<>(RECONSTRUCTION)),
                    opened.reconstruct(new ArrayList<>(RECONSTRUCTION)), "reopened reconstruction");
            assertNodes(expected.getNode(), opened.getNode(), "stored after reopened reconstruction");
            assertEquals(printed(expected), printed(opened));
        } else {
            throw new IllegalArgumentException("Unknown client mode: " + args[0]);
        }
    }

    private static <T> void checkOrdering(List<T> input, List<T> sorted) throws Exception {
        List<T> mutableKeys = new ArrayList<>(input);
        MerkleTree<T> tree = GrpcMerkleTree.build(endpoints(), mutableKeys);
        assertEquals(sorted, mutableKeys, "caller-visible order for " + input);
        assertNodes(memory(sorted).getNode(), tree.getNode(), "root for " + input);
    }

    @SuppressWarnings("unchecked")
    private static <T> MerkleTree<T> memory(List<T> keys) throws MerkleTreeException {
        return MemoryBasedMerkleTree.Builder.create().keySpaces(new ArrayList<>(keys)).build();
    }

    private static void assertNodes(MerkleNode expected, MerkleNode actual, String position) {
        if (expected == null) {
            assertNull(actual, position);
            return;
        }
        assertNotNull(actual, position);
        assertArrayEquals(expected.getValue(), actual.getValue(), position + " digest");
        assertNodes(expected.getLeftChild(), actual.getLeftChild(), position + "/left");
        assertNodes(expected.getRightChild(), actual.getRightChild(), position + "/right");
    }

    private static String printed(MerkleTree<?> tree) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream original = System.out;
        try (PrintStream captured = new PrintStream(bytes, true, StandardCharsets.UTF_8.name())) {
            System.setOut(captured);
            try {
                tree.prettyPrintTree();
            } finally {
                System.setOut(original);
            }
        }
        // Legacy printing uses byte[].toString(); only the object identity varies across trees.
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8)
                .replaceAll("(?m)\\[B@[0-9a-fA-F]+$", "[B@<identity>");
    }

    private static List<String> endpoints() {
        return Arrays.asList(workers.get(0).endpoint(), workers.get(1).endpoint());
    }

    private static void runClient(String mode, List<String> endpoints, Path reference, Path log) throws Exception {
        Process process = launch(log.getParent(), log, GrpcMerkleTreeContractTest.class, mode,
                endpoints.get(0), endpoints.get(1), reference.toAbsolutePath().toString());
        try {
            if (!process.waitFor(45, TimeUnit.SECONDS)) {
                fail(mode + " client timed out:\n" + readLog(log));
            }
            assertEquals(0, process.exitValue(), () -> mode + " client failed:\n" + readLog(log));
        } finally {
            stop(process);
        }
    }

    private static Process launch(Path directory, Path log, Class<?> entry, String... args) throws IOException {
        List<String> command = new ArrayList<>(Arrays.asList(
                Paths.get(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", runtimeClasspath(), entry.getName()));
        Collections.addAll(command, args);
        return new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true)
                .redirectOutput(log.toFile()).start();
    }

    private static String runtimeClasspath() throws IOException {
        Set<String> entries = new LinkedHashSet<>();
        for (String entry : System.getProperty("java.class.path").split(Pattern.quote(File.pathSeparator))) {
            entries.add(new File(entry).getAbsolutePath());
        }
        // Gradle loads the test runtime classpath through a separate class loader.
        for (ClassLoader loader = GrpcMerkleTreeContractTest.class.getClassLoader();
             loader != null; loader = loader.getParent()) {
            if (loader instanceof URLClassLoader) {
                for (URL url : ((URLClassLoader) loader).getURLs()) {
                    if ("file".equals(url.getProtocol())) {
                        try {
                            entries.add(Paths.get(url.toURI()).toAbsolutePath().toString());
                        } catch (java.net.URISyntaxException e) {
                            throw new IOException("Invalid classpath URL: " + url, e);
                        }
                    }
                }
            }
        }
        return String.join(File.pathSeparator, entries);
    }

    private static String readLog(Path log) {
        try {
            return new String(Files.readAllBytes(log), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "Could not read " + log + ": " + e;
        }
    }

    private static void stop(Process process) throws InterruptedException {
        if (process.isAlive()) {
            process.destroyForcibly();
            assertTrue(process.waitFor(10, TimeUnit.SECONDS), "child JVM did not stop");
        }
    }

    private static final class Worker implements AutoCloseable {
        private final int port;
        private final Process process;

        private Worker(int port, Process process) {
            this.port = port;
            this.process = process;
        }

        static Worker start(Path directory) throws Exception {
            Files.createDirectory(directory);
            int port;
            try (ServerSocket reservation = new ServerSocket()) {
                reservation.bind(new InetSocketAddress(LOOPBACK, 0));
                port = reservation.getLocalPort();
            }
            Path log = directory.resolve("worker.log");
            Process process = launch(directory, log, GrpcMerkleWorker.class, Integer.toString(port));
            boolean ready = false;
            try {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
                while (process.isAlive() && System.nanoTime() < deadline) {
                    try (Socket probe = new Socket()) {
                        probe.connect(new InetSocketAddress(LOOPBACK, port), 100);
                        ready = true;
                        return new Worker(port, process);
                    } catch (IOException notListeningYet) {
                        Thread.sleep(50);
                    }
                }
                throw new AssertionError("Worker did not listen on " + port + ":\n" + readLog(log));
            } finally {
                if (!ready) {
                    stop(process);
                }
            }
        }

        String endpoint() {
            return LOOPBACK + ":" + port;
        }

        @Override
        public void close() throws InterruptedException {
            stop(process);
        }
    }

    private static final class CustomKey implements Serializable {
        private static final long serialVersionUID = 1L;
        private final int value;

        private CustomKey(int value) {
            this.value = value;
        }
    }
}

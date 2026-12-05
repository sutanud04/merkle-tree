import com.innovation.merkle.DistributedMerkleTree;
import com.innovation.merkle.MerkleParticipant;
import com.innovation.merkle.MerkleTree;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@Tag("participant-integration")
class DistributedMerkleTreeParticipantIntegrationTest {
    @Test
    @Timeout(60)
    void twoHostsCompleteLeavesForTheSameTree() throws Exception {
        // Run ./gradlew participantIntegration with a production participant on a second host.
        String remoteHost = System.getenv("MERKLE_REMOTE_HOST");
        String remotePortText = System.getenv("MERKLE_REMOTE_PORT");
        assumeTrue(remoteHost != null || remotePortText != null,
                "Set MERKLE_REMOTE_HOST and MERKLE_REMOTE_PORT to a participant on a separate host");
        assertTrue(remoteHost != null && !remoteHost.trim().isEmpty(), "MERKLE_REMOTE_HOST is required");
        assertNotNull(remotePortText, "MERKLE_REMOTE_PORT is required");
        int remotePort = Integer.parseInt(remotePortText);
        assertTrue(remotePort > 0 && remotePort <= 65535, "MERKLE_REMOTE_PORT must be a TCP port");
        for (InetAddress address : InetAddress.getAllByName(remoteHost)) {
            assertFalse(address.isAnyLocalAddress() || address.isLoopbackAddress()
                            || NetworkInterface.getByInetAddress(address) != null,
                    "The second participant must not be on the Gradle test host: " + address);
        }

        String localHost = "127.0.0.1";
        List<String> keys = Arrays.asList("fig", "date", "apple", "grape", "date", "cherry", "banana");
        try (MerkleParticipant local = MerkleParticipant.start(localHost, 0)) {
            DistributedMerkleTree<String> built = DistributedMerkleTree.Builder.<String>create()
                    .keySpaces(new ArrayList<>(keys))
                    .participant(localHost, local.getPort())
                    .participant(remoteHost, remotePort)
                    .build();
            UUID constructionId = built.getConstructionId();
            assertNotNull(constructionId, "construction identifier for querying both hosts");
            List<Integer> localLeaves = MerkleParticipant.completedLeafIndices(
                    localHost, local.getPort(), constructionId);
            List<Integer> remoteLeaves = MerkleParticipant.completedLeafIndices(remoteHost, remotePort, constructionId);
            assertNotNull(localLeaves, "local contribution report");
            assertNotNull(remoteLeaves, "remote contribution report");
            assertFalse(localLeaves.isEmpty(), "the local host must complete leaves for " + constructionId);
            assertFalse(remoteLeaves.isEmpty(), "the remote host must complete leaves for " + constructionId);

            Set<Integer> expected = new HashSet<>();
            for (int i = 0; i < keys.size(); i++) {
                expected.add(i);
            }
            Set<Integer> completed = new HashSet<>(localLeaves);
            completed.addAll(remoteLeaves);
            assertEquals(expected, completed, "leaf indices reported by local=" + localLeaves + ", remote=" + remoteLeaves);

            MerkleTree<String> tree = built;
            DistributedMerkleTreeContractTest.assertNodes(
                    DistributedMerkleTreeContractTest.reference(keys).getNode(), tree.getNode());
        }
    }
}

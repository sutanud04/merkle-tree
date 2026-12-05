package com.innovation.merkle;

import com.innovation.model.MerkleNode;
import com.innovation.model.MerkleTreeException;
import com.innovation.util.MerkleTreeUtil;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.stub.ClientCalls;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public final class DistributedMerkleTree<T> implements MerkleTree<T> {
    private final List<InetSocketAddress> participants;
    private final UUID constructionId;
    private final MerkleNode root;

    private DistributedMerkleTree(List<T> keys, Set<InetSocketAddress> participants) {
        this.participants = new ArrayList<>(participants);
        this.constructionId = UUID.randomUUID();
        this.root = buildDistributed(keys, constructionId);
    }

    public static final class Builder<T> {
        private final Set<InetSocketAddress> participants = new LinkedHashSet<>();
        private List<T> keys;

        private Builder() {
        }

        public static <T> Builder<T> create() {
            return new Builder<>();
        }

        public Builder<T> keySpaces(List<T> keys) {
            this.keys = keys;
            return this;
        }

        public Builder<T> comparator(Comparator<T> comparator) {
            // Supported keys always use natural ordering, as in the memory builder.
            return this;
        }

        public Builder<T> participant(String host, int port) {
            Objects.requireNonNull(host, "host");
            if (host.trim().isEmpty() || port < 1 || port > 65535) {
                throw new IllegalArgumentException("A participant requires a host and a port from 1 to 65535");
            }
            participants.add(InetSocketAddress.createUnresolved(host, port));
            return this;
        }

        public DistributedMerkleTree<T> build() throws MerkleTreeException {
            if (keys.isEmpty()) {
                throw new MerkleTreeException("Tree can't be constructed without any elements");
            }
            T first = keys.get(0);
            if (!first.getClass().isPrimitive() && !MerkleTreeUtil.isWrapperClass(first)) {
                throw new MerkleTreeException("Please set comparator property for the custom object");
            }
            if (participants.size() < 2) {
                throw new MerkleTreeException("At least two distinct participant endpoints are required");
            }
            keys.sort(null);
            return new DistributedMerkleTree<>(keys, participants);
        }
    }

    public UUID getConstructionId() {
        return constructionId;
    }

    @Override
    public boolean isIdentical(MerkleTree tree) {
        return MerkleTreeOperations.sameNodes(root, tree.getNode());
    }

    @Override
    public MerkleNode reconstruct(List<T> keys) {
        return keys.isEmpty() ? null : buildDistributed(keys, UUID.randomUUID());
    }

    @Override
    public MerkleNode getNode() {
        return root;
    }

    @Override
    public void prettyPrintTree() {
        StringBuilder output = new StringBuilder();
        MerkleTreeOperations.traversePreOrder(output, "", "", root);
        System.out.println(output);
    }

    private MerkleNode buildDistributed(List<T> keys, UUID operationId) {
        byte[][] hashes = new byte[keys.size()][];
        int activeParticipants = Math.min(participants.size(), Math.max(2, hashes.length));
        List<ManagedChannel> channels = new ArrayList<>(activeParticipants);
        try {
            for (int i = 0; i < activeParticipants; i++) {
                InetSocketAddress endpoint = participants.get(i);
                channels.add(ParticipantRpc.channel(endpoint.getHostString(), endpoint.getPort()));
            }
            int index = 0;
            for (T key : keys) {
                byte[] serialized = MerkleTreeOperations.serialize(key);
                if (serialized.length > ParticipantRpc.MAX_LEAF_BYTES) {
                    throw new IllegalArgumentException("Serialized key exceeds the participant message limit");
                }
                ParticipantRpc.LeafRequest request = new ParticipantRpc.LeafRequest(operationId, index, serialized);
                hashes[index] = hashLeaf(channels.get(index % activeParticipants), request);
                if (hashes.length == 1 && !Arrays.equals(hashes[index], hashLeaf(channels.get(1), request))) {
                    throw Status.DATA_LOSS.withDescription("Participants disagreed on the singleton leaf digest")
                            .asRuntimeException();
                }
                index++;
            }
            return buildNodes(hashes, 0, hashes.length);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to serialize a Merkle leaf", e);
        } finally {
            for (ManagedChannel channel : channels) {
                channel.shutdownNow();
            }
        }
    }

    private static byte[] hashLeaf(ManagedChannel channel, ParticipantRpc.LeafRequest request) {
        return ClientCalls.blockingUnaryCall(channel, ParticipantRpc.HASH_LEAF, ParticipantRpc.callOptions(), request);
    }

    private static MerkleNode buildNodes(byte[][] hashes, int start, int end) {
        if (end - start == 1) {
            return new MerkleNode().buildNode(hashes[start], null, null);
        }
        int middle = start + (end - start) / 2;
        return MerkleTreeOperations.parent(buildNodes(hashes, start, middle), buildNodes(hashes, middle, end));
    }
}

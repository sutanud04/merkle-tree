package com.innovation.merkle;

import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.ServerServiceDefinition;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.ServerCalls;
import io.grpc.stub.StreamObserver;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public final class MerkleParticipant implements AutoCloseable {
    private final Server server;

    private MerkleParticipant(Server server) {
        this.server = server;
    }

    public static MerkleParticipant start(String bindHost, int port) throws IOException {
        Objects.requireNonNull(bindHost, "bindHost");
        if (bindHost.trim().isEmpty()) {
            throw new IllegalArgumentException("bindHost must not be blank");
        }
        LeafService service = new LeafService();
        Server server = NettyServerBuilder.forAddress(new InetSocketAddress(bindHost, port))
                .maxInboundMessageSize(ParticipantRpc.MAX_WIRE_BYTES)
                .addService(service.definition())
                .build()
                .start();
        return new MerkleParticipant(server);
    }

    public int getPort() {
        return server.getPort();
    }

    public static List<Integer> completedLeafIndices(String host, int port, UUID constructionId) {
        Objects.requireNonNull(constructionId, "constructionId");
        ManagedChannel channel = ParticipantRpc.channel(host, port);
        try {
            return ClientCalls.blockingUnaryCall(channel, ParticipantRpc.COMPLETED_LEAF_INDICES,
                    ParticipantRpc.callOptions(), constructionId);
        } finally {
            channel.shutdownNow();
        }
    }

    @Override
    public void close() {
        server.shutdown();
        try {
            if (!server.awaitTermination(5, TimeUnit.SECONDS)) {
                server.shutdownNow();
            }
        } catch (InterruptedException e) {
            server.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    public static void main(String[] args) throws IOException, InterruptedException {
        if (args.length != 2) {
            throw new IllegalArgumentException("Usage: MerkleParticipant <bindHost> <port>");
        }
        try (MerkleParticipant participant = start(args[0], Integer.parseInt(args[1]))) {
            Thread shutdownHook = new Thread(participant::close, "merkle-participant-shutdown");
            Runtime runtime = Runtime.getRuntime();
            runtime.addShutdownHook(shutdownHook);
            try {
                System.out.println("Merkle participant listening on " + args[0] + ":" + participant.getPort());
                participant.server.awaitTermination();
            } finally {
                if (!shutdownHook.isAlive()) {
                    try {
                        runtime.removeShutdownHook(shutdownHook);
                    } catch (IllegalStateException ignored) {
                        // JVM shutdown has already begun.
                    }
                }
            }
        }
    }

    private static final class LeafService {
        private static final int MAX_RECENT_OPERATIONS = 128;
        private final Map<UUID, TreeSet<Integer>> recent = new LinkedHashMap<>(16, 0.75f, true);
        private int trackedIndices;

        ServerServiceDefinition definition() {
            return ServerServiceDefinition.builder(ParticipantRpc.SERVICE_NAME)
                    .addMethod(ParticipantRpc.HASH_LEAF, ServerCalls.asyncUnaryCall(this::hashLeaf))
                    .addMethod(ParticipantRpc.COMPLETED_LEAF_INDICES,
                            ServerCalls.asyncUnaryCall(this::completedIndices))
                    .build();
        }

        private void hashLeaf(ParticipantRpc.LeafRequest request, StreamObserver<byte[]> response) {
            byte[] digest = MerkleTreeOperations.sha256(request.serializedKey);
            try {
                record(request.operationId, request.index);
            } catch (StatusRuntimeException e) {
                response.onError(e);
                return;
            }
            response.onNext(digest);
            response.onCompleted();
        }

        private void completedIndices(UUID id, StreamObserver<List<Integer>> response) {
            response.onNext(snapshot(id));
            response.onCompleted();
        }

        private synchronized void record(UUID id, int index) {
            TreeSet<Integer> indices = recent.computeIfAbsent(id, ignored -> new TreeSet<>());
            if (indices.contains(index)) {
                return;
            }
            // The operation being updated is most recent and is never the one evicted here.
            while (recent.size() > MAX_RECENT_OPERATIONS
                    || (trackedIndices >= ParticipantRpc.MAX_COMPLETED_INDICES && recent.size() > 1)) {
                Iterator<TreeSet<Integer>> oldest = recent.values().iterator();
                trackedIndices -= oldest.next().size();
                oldest.remove();
            }
            if (trackedIndices >= ParticipantRpc.MAX_COMPLETED_INDICES) {
                throw Status.RESOURCE_EXHAUSTED.withDescription("Too many leaves for one participant operation")
                        .asRuntimeException();
            }
            indices.add(index);
            trackedIndices++;
        }

        private synchronized List<Integer> snapshot(UUID id) {
            TreeSet<Integer> indices = recent.get(id);
            return indices == null ? Collections.emptyList() : new ArrayList<>(indices);
        }
    }
}

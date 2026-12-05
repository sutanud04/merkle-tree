package com.innovation.merkle;

import io.grpc.MethodDescriptor;
import io.grpc.Server;
import io.grpc.ServerServiceDefinition;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.ServerCalls;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;

public final class GrpcMerkleWorker {
    private final ConcurrentMap<UUID, Replica> trees = new ConcurrentHashMap<>();

    private GrpcMerkleWorker() {
    }

    public static void main(String[] args) throws IOException, InterruptedException {
        if (args.length != 1) {
            throw new IllegalArgumentException("Usage: GrpcMerkleWorker <port>");
        }
        int port = Integer.parseInt(args[0]);
        GrpcMerkleWorker worker = new GrpcMerkleWorker();
        Server server = NettyServerBuilder.forAddress(new InetSocketAddress("127.0.0.1", port))
                .maxInboundMessageSize(Integer.MAX_VALUE)
                .addService(worker.service())
                .build()
                .start();
        Runtime.getRuntime().addShutdownHook(new Thread(server::shutdownNow, "merkle-worker-shutdown"));
        report("READY " + server.getPort());
        try {
            server.awaitTermination();
        } finally {
            server.shutdownNow();
        }
    }

    private ServerServiceDefinition service() {
        ServerServiceDefinition.Builder service = ServerServiceDefinition.builder(
                MethodDescriptor.extractFullServiceName(GrpcNodeRpc.COMPUTE_LEAF.getFullMethodName()));
        bind(service, GrpcNodeRpc.COMPUTE_LEAF, this::computeLeaf);
        bind(service, GrpcNodeRpc.COMPUTE_PARENT, this::computeParent);
        bind(service, GrpcNodeRpc.PUT_NODE, this::put);
        bind(service, GrpcNodeRpc.COMMIT, this::commit);
        bind(service, GrpcNodeRpc.RESOLVE, this::resolve);
        bind(service, GrpcNodeRpc.READ_NODE, this::read);
        return service.build();
    }

    private static void bind(ServerServiceDefinition.Builder service, MethodDescriptor<GrpcNodeRpc.Request, byte[]> method,
                             Function<GrpcNodeRpc.Request, byte[]> operation) {
        service.addMethod(method, ServerCalls.asyncUnaryCall((request, observer) -> {
            byte[] response;
            try {
                response = operation.apply(request);
            } catch (StatusRuntimeException e) {
                observer.onError(e);
                return;
            }
            observer.onNext(response);
            observer.onCompleted();
        }));
    }

    private byte[] computeLeaf(GrpcNodeRpc.Request request) {
        byte[] digest = MerkleTreeSupport.hashLeaf(request.payload);
        report("COMPUTED " + request.treeId + ' ' + request.position);
        return digest;
    }

    private byte[] computeParent(GrpcNodeRpc.Request request) {
        int split = request.payload.length / 2;
        byte[] digest = MerkleTreeSupport.hashParent(Arrays.copyOfRange(request.payload, 0, split),
                Arrays.copyOfRange(request.payload, split, request.payload.length));
        report("COMPUTED " + request.treeId + ' ' + request.position);
        return digest;
    }

    private byte[] put(GrpcNodeRpc.Request request) {
        GrpcNodeRpc.NodeRecord record = GrpcNodeRpc.NodeRecord.decode(request.payload);
        trees.computeIfAbsent(request.treeId, ignored -> new Replica()).put(request.position, record);
        return GrpcNodeRpc.EMPTY;
    }

    private byte[] commit(GrpcNodeRpc.Request request) {
        requireRoot(request);
        Replica replica = trees.get(request.treeId);
        if (replica == null) {
            throw Status.FAILED_PRECONDITION.withDescription("No nodes to commit").asRuntimeException();
        }
        replica.commit();
        return GrpcNodeRpc.EMPTY;
    }

    private byte[] resolve(GrpcNodeRpc.Request request) {
        requireRoot(request);
        replica(request.treeId).read(GrpcNodeRpc.ROOT);
        return GrpcNodeRpc.EMPTY;
    }

    private byte[] read(GrpcNodeRpc.Request request) {
        byte[] record = replica(request.treeId).read(request.position).encode();
        report("READ " + request.treeId + ' ' + request.position);
        return record;
    }

    private Replica replica(UUID treeId) {
        Replica replica = trees.get(treeId);
        if (replica == null) {
            throw notFound();
        }
        return replica;
    }

    private static void requireRoot(GrpcNodeRpc.Request request) {
        if (!GrpcNodeRpc.ROOT.equals(request.position)) {
            throw Status.INVALID_ARGUMENT.withDescription("Expected the root position").asRuntimeException();
        }
    }

    private static StatusRuntimeException notFound() {
        return Status.NOT_FOUND.withDescription("No committed node at this position").asRuntimeException();
    }

    private static void report(String line) {
        System.out.println(line);
        System.out.flush();
    }

    private static final class Replica {
        private final Map<String, GrpcNodeRpc.NodeRecord> records = new HashMap<>();
        private boolean committed;

        synchronized void put(String position, GrpcNodeRpc.NodeRecord record) {
            GrpcNodeRpc.NodeRecord existing = records.get(position);
            if (existing != null) {
                if (!existing.sameAs(record)) {
                    throw Status.ALREADY_EXISTS.withDescription("Conflicting node at " + position)
                            .asRuntimeException();
                }
                return;
            }
            if (committed) {
                throw Status.FAILED_PRECONDITION.withDescription("Replica is already committed")
                        .asRuntimeException();
            }
            records.put(position, record);
        }

        synchronized void commit() {
            if (!committed) {
                if (countReachable(GrpcNodeRpc.ROOT) != records.size()) {
                    throw Status.FAILED_PRECONDITION.withDescription("Replica contains unreachable nodes")
                            .asRuntimeException();
                }
                committed = true;
            }
        }

        private long countReachable(String position) {
            GrpcNodeRpc.NodeRecord record = records.get(position);
            if (record == null) {
                throw Status.FAILED_PRECONDITION.withDescription("Missing node at " + position)
                        .asRuntimeException();
            }
            return record.isBranch() ? 1 + countReachable(position + 'L') + countReachable(position + 'R') : 1;
        }

        synchronized GrpcNodeRpc.NodeRecord read(String position) {
            GrpcNodeRpc.NodeRecord record = committed ? records.get(position) : null;
            if (record == null) {
                throw notFound();
            }
            return record;
        }
    }
}

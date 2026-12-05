package com.innovation.merkle;

import com.innovation.util.MerkleTreeUtil;
import io.grpc.CallOptions;
import io.grpc.ManagedChannel;
import io.grpc.MethodDescriptor;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.stub.ClientCalls;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

final class GrpcNodeRpc {
    private static final String SERVICE = "merkle.NodeWorker";
    private static final int DIGEST_BYTES = 32;
    private static final int RECORD_BYTES = DIGEST_BYTES + 1;
    private static final int MAX_POSITION_LENGTH = 32;
    private static final int MAX_LEAF_BYTES = Integer.MAX_VALUE - 16 - 2 - MAX_POSITION_LENGTH;
    private static final long DEADLINE_SECONDS = 2;
    static final String ROOT = "r";
    static final byte[] EMPTY = new byte[0];

    static final MethodDescriptor<Request, byte[]> COMPUTE_LEAF =
            method("ComputeLeaf", 1, MAX_LEAF_BYTES, DIGEST_BYTES);
    static final MethodDescriptor<Request, byte[]> COMPUTE_PARENT =
            method("ComputeParent", DIGEST_BYTES * 2, DIGEST_BYTES * 2, DIGEST_BYTES);
    static final MethodDescriptor<Request, byte[]> PUT_NODE =
            method("PutNode", RECORD_BYTES, RECORD_BYTES, 0);
    static final MethodDescriptor<Request, byte[]> COMMIT = method("Commit", 0, 0, 0);
    static final MethodDescriptor<Request, byte[]> RESOLVE = method("Resolve", 0, 0, 0);
    static final MethodDescriptor<Request, byte[]> READ_NODE = method("ReadNode", 0, 0, RECORD_BYTES);

    private GrpcNodeRpc() {
    }

    static List<Endpoint> parseEndpoints(List<String> addresses) {
        if (addresses == null || addresses.isEmpty()) {
            throw new IllegalArgumentException("At least one worker endpoint is required");
        }
        List<Endpoint> endpoints = new ArrayList<>(addresses.size());
        Set<String> seen = new HashSet<>();
        for (String address : addresses) {
            URI uri = URI.create("grpc://" + address);
            String host = uri.getHost();
            int port = uri.getPort();
            if (host == null || port < 1 || port > 65535 || uri.getRawUserInfo() != null
                    || !uri.getRawPath().isEmpty() || uri.getRawQuery() != null
                    || uri.getRawFragment() != null) {
                throw new IllegalArgumentException("Expected a worker endpoint in host:port form: " + address);
            }
            if (host.startsWith("[")) {
                host = host.substring(1, host.length() - 1);
            }
            if (!seen.add(host.toLowerCase(Locale.ROOT) + ':' + port)) {
                throw new IllegalArgumentException("Duplicate worker endpoint: " + address);
            }
            endpoints.add(new Endpoint(host, port));
        }
        return Collections.unmodifiableList(endpoints);
    }

    static final class Endpoint {
        private final String host;
        private final int port;

        private Endpoint(String host, int port) {
            this.host = host;
            this.port = port;
        }
    }

    static final class Request {
        final UUID treeId;
        final String position;
        final byte[] payload;

        Request(UUID treeId, String position, byte[] payload) {
            this.treeId = treeId;
            this.position = position;
            this.payload = payload;
        }
    }

    static final class NodeRecord {
        private final byte[] bytes;

        NodeRecord(boolean branch, byte[] digest) {
            checkLength(digest.length, DIGEST_BYTES, DIGEST_BYTES);
            bytes = new byte[RECORD_BYTES];
            bytes[0] = (byte) (branch ? 1 : 0);
            System.arraycopy(digest, 0, bytes, 1, DIGEST_BYTES);
        }

        private NodeRecord(byte[] bytes) {
            this.bytes = bytes.clone();
        }

        static NodeRecord decode(byte[] bytes) {
            checkLength(bytes.length, RECORD_BYTES, RECORD_BYTES);
            if (bytes[0] != 0 && bytes[0] != 1) {
                throw invalid("Invalid node kind");
            }
            return new NodeRecord(bytes);
        }

        boolean isBranch() {
            return bytes[0] == 1;
        }

        byte[] digest() {
            return Arrays.copyOfRange(bytes, 1, bytes.length);
        }

        byte[] encode() {
            return bytes.clone();
        }

        boolean sameAs(NodeRecord other) {
            return Arrays.equals(bytes, other.bytes);
        }
    }

    private static MethodDescriptor<Request, byte[]> method(String name, int min, int max, int replySize) {
        return MethodDescriptor.<Request, byte[]>newBuilder()
                .setType(MethodDescriptor.MethodType.UNARY)
                .setFullMethodName(MethodDescriptor.generateFullMethodName(SERVICE, name))
                .setRequestMarshaller(new MethodDescriptor.Marshaller<Request>() {
                    @Override
                    public InputStream stream(Request request) {
                        checkPosition(request.position);
                        checkLength(request.payload.length, min, max);
                        ByteArrayOutputStream header = new ByteArrayOutputStream();
                        try (DataOutputStream out = new DataOutputStream(header)) {
                            out.writeLong(request.treeId.getMostSignificantBits());
                            out.writeLong(request.treeId.getLeastSignificantBits());
                            out.writeUTF(request.position);
                        } catch (IOException e) {
                            throw Status.INTERNAL.withDescription("Could not encode node request")
                                    .withCause(e).asRuntimeException();
                        }
                        return new SequenceInputStream(new ByteArrayInputStream(header.toByteArray()),
                                new ByteArrayInputStream(request.payload));
                    }

                    @Override
                    public Request parse(InputStream stream) {
                        DataInputStream in = new DataInputStream(stream);
                        try {
                            UUID treeId = new UUID(in.readLong(), in.readLong());
                            String position = in.readUTF();
                            checkPosition(position);
                            return new Request(treeId, position, readPayload(in, min, max));
                        } catch (IOException e) {
                            throw invalid("Malformed node request").getStatus().withCause(e).asRuntimeException();
                        }
                    }
                })
                .setResponseMarshaller(new MethodDescriptor.Marshaller<byte[]>() {
                    @Override
                    public InputStream stream(byte[] response) {
                        checkLength(response.length, replySize, replySize);
                        return new ByteArrayInputStream(response);
                    }

                    @Override
                    public byte[] parse(InputStream stream) {
                        try {
                            return readPayload(new DataInputStream(stream), replySize, replySize);
                        } catch (IOException e) {
                            throw Status.INTERNAL.withDescription("Malformed node response")
                                    .withCause(e).asRuntimeException();
                        }
                    }
                })
                .build();
    }

    private static byte[] readPayload(DataInputStream in, int min, int max) throws IOException {
        if (min == max) {
            byte[] payload = new byte[min];
            in.readFully(payload);
            if (in.read() != -1) {
                throw invalid("Unexpected trailing payload bytes");
            }
            return payload;
        }
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = in.read(buffer)) != -1) {
            if (count > max - payload.size()) {
                throw invalid("Payload exceeds the maximum length");
            }
            payload.write(buffer, 0, count);
        }
        checkLength(payload.size(), min, max);
        return payload.toByteArray();
    }

    static boolean isPosition(String position) {
        if (position.isEmpty() || position.length() > MAX_POSITION_LENGTH || position.charAt(0) != 'r') {
            return false;
        }
        for (int i = 1; i < position.length(); i++) {
            char side = position.charAt(i);
            if (side != 'L' && side != 'R') {
                return false;
            }
        }
        return true;
    }

    private static void checkPosition(String position) {
        if (!isPosition(position)) {
            throw invalid("Invalid node position");
        }
    }

    private static void checkLength(int length, int min, int max) {
        if (length < min || length > max) {
            throw invalid("Invalid payload length: " + length);
        }
    }

    private static StatusRuntimeException invalid(String message) {
        return Status.INVALID_ARGUMENT.withDescription(message).asRuntimeException();
    }

    static final class Session implements AutoCloseable {
        private final List<Endpoint> endpoints;
        private final ManagedChannel[] channels;
        private final boolean[] candidates;
        private final UUID treeId;
        private int nextCompute;

        Session(List<Endpoint> endpoints, UUID treeId) {
            this.endpoints = endpoints;
            this.treeId = treeId;
            channels = new ManagedChannel[endpoints.size()];
            candidates = new boolean[endpoints.size()];
            Arrays.fill(candidates, true);
        }

        byte[] computeLeaf(String position, byte[] serializedKey) {
            return compute(COMPUTE_LEAF, position, serializedKey);
        }

        byte[] computeParent(String position, byte[] left, byte[] right) {
            return compute(COMPUTE_PARENT, position, MerkleTreeUtil.concat(left, right));
        }

        private byte[] compute(MethodDescriptor<Request, byte[]> method, String position, byte[] payload) {
            int preferred = nextCompute;
            nextCompute = nextIndex(nextCompute);
            return tryWorkers(method, new Request(treeId, position, payload), preferred, false);
        }

        void put(String position, NodeRecord record) {
            publish(PUT_NODE, new Request(treeId, position, record.encode()));
        }

        void commit() {
            publish(COMMIT, new Request(treeId, ROOT, EMPTY));
        }

        private void publish(MethodDescriptor<Request, byte[]> method, Request request) {
            boolean acknowledged = false;
            StatusRuntimeException last = null;
            for (int i = 0; i < candidates.length; i++) {
                if (candidates[i]) {
                    try {
                        call(i, method, request);
                        acknowledged = true;
                    } catch (StatusRuntimeException e) {
                        if (!unavailable(e)) {
                            throw e;
                        }
                        // A missed write disqualifies this replica from publication.
                        candidates[i] = false;
                        last = e;
                    }
                }
            }
            if (!acknowledged) {
                throw exhausted(method, request, last);
            }
        }

        void resolve() {
            tryWorkers(RESOLVE, new Request(treeId, ROOT, EMPTY), 0, true);
        }

        NodeRecord read(String position) {
            return NodeRecord.decode(tryWorkers(READ_NODE, new Request(treeId, position, EMPTY), 0, true));
        }

        private byte[] tryWorkers(MethodDescriptor<Request, byte[]> method, Request request,
                                  int start, boolean retryMissing) {
            StatusRuntimeException last = null;
            int index = start;
            for (int attempt = 0; attempt < channels.length; attempt++) {
                try {
                    return call(index, method, request);
                } catch (StatusRuntimeException e) {
                    if (!unavailable(e) && !(retryMissing && e.getStatus().getCode() == Status.Code.NOT_FOUND)) {
                        throw e;
                    }
                    last = e;
                }
                index = nextIndex(index);
            }
            throw exhausted(method, request, last);
        }

        private int nextIndex(int index) {
            return (index + 1) % channels.length;
        }

        private byte[] call(int index, MethodDescriptor<Request, byte[]> method, Request request) {
            if (channels[index] == null) {
                Endpoint endpoint = endpoints.get(index);
                channels[index] = NettyChannelBuilder.forAddress(endpoint.host, endpoint.port)
                        .usePlaintext().disableRetry().build();
            }
            return ClientCalls.blockingUnaryCall(channels[index], method,
                    CallOptions.DEFAULT.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS), request);
        }

        private static boolean unavailable(StatusRuntimeException failure) {
            Status.Code code = failure.getStatus().getCode();
            return code == Status.Code.UNAVAILABLE || code == Status.Code.DEADLINE_EXCEEDED;
        }

        private static IllegalStateException exhausted(MethodDescriptor<Request, byte[]> method,
                                                       Request request, StatusRuntimeException cause) {
            return new IllegalStateException("No worker completed " + method.getFullMethodName()
                    + " for tree " + request.treeId + " at " + request.position, cause);
        }

        @Override
        public void close() {
            for (ManagedChannel channel : channels) {
                if (channel != null) {
                    channel.shutdownNow();
                }
            }
        }
    }
}

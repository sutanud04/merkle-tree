package com.innovation.merkle;

import io.grpc.CallOptions;
import io.grpc.ManagedChannel;
import io.grpc.MethodDescriptor;
import io.grpc.Status;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

final class ParticipantRpc {
    static final String SERVICE_NAME = "com.innovation.merkle.MerkleParticipant";
    static final int MAX_LEAF_BYTES = 16 * 1024 * 1024;
    static final int MAX_WIRE_BYTES = MAX_LEAF_BYTES + 2 * Long.BYTES + 2 * Integer.BYTES;
    static final int MAX_COMPLETED_INDICES = 262_144;
    private static final int DIGEST_BYTES = 32;

    static final MethodDescriptor<LeafRequest, byte[]> HASH_LEAF = unary("HashLeaf",
            marshaller(ParticipantRpc::writeLeaf, ParticipantRpc::readLeaf),
            marshaller(ParticipantRpc::writeDigest, in -> readBytes(in, DIGEST_BYTES)));

    static final MethodDescriptor<UUID, List<Integer>> COMPLETED_LEAF_INDICES = unary("CompletedLeafIndices",
            marshaller(ParticipantRpc::writeId, ParticipantRpc::readId),
            marshaller(ParticipantRpc::writeIndices, ParticipantRpc::readIndices));

    private ParticipantRpc() {
    }

    static ManagedChannel channel(String host, int port) {
        return NettyChannelBuilder.forAddress(host, port)
                .usePlaintext()
                .maxInboundMessageSize(MAX_WIRE_BYTES)
                .build();
    }

    static CallOptions callOptions() {
        return CallOptions.DEFAULT.withDeadlineAfter(5, TimeUnit.SECONDS);
    }

    static final class LeafRequest {
        final UUID operationId;
        final int index;
        final byte[] serializedKey;

        LeafRequest(UUID operationId, int index, byte[] serializedKey) {
            this.operationId = operationId;
            this.index = index;
            this.serializedKey = serializedKey;
        }
    }

    private static void writeLeaf(DataOutputStream out, LeafRequest request) throws IOException {
        if (request.index < 0 || request.serializedKey.length > MAX_LEAF_BYTES) {
            throw new IOException("Invalid leaf index or length");
        }
        writeId(out, request.operationId);
        out.writeInt(request.index);
        out.writeInt(request.serializedKey.length);
        out.write(request.serializedKey);
    }

    private static LeafRequest readLeaf(DataInputStream in) throws IOException {
        UUID operationId = readId(in);
        int index = in.readInt();
        int length = in.readInt();
        if (index < 0 || length < 0 || length > MAX_LEAF_BYTES) {
            throw new IOException("Invalid leaf index or length");
        }
        return new LeafRequest(operationId, index, readBytes(in, length));
    }

    private static void writeDigest(DataOutputStream out, byte[] digest) throws IOException {
        if (digest.length != DIGEST_BYTES) {
            throw new IOException("Invalid SHA-256 digest length");
        }
        out.write(digest);
    }

    private static byte[] readBytes(DataInputStream in, int length) throws IOException {
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return bytes;
    }

    private static void writeId(DataOutputStream out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }

    private static UUID readId(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    private static void writeIndices(DataOutputStream out, List<Integer> indices) throws IOException {
        if (indices.size() > MAX_COMPLETED_INDICES) {
            throw new IOException("Too many completed indices");
        }
        out.writeInt(indices.size());
        for (int index : indices) {
            out.writeInt(index);
        }
    }

    private static List<Integer> readIndices(DataInputStream in) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > MAX_COMPLETED_INDICES) {
            throw new IOException("Invalid completed-index count");
        }
        List<Integer> indices = new ArrayList<>(count);
        int previous = -1;
        for (int i = 0; i < count; i++) {
            int index = in.readInt();
            if (index <= previous) {
                throw new IOException("Expected unique, ascending, nonnegative indices");
            }
            indices.add(index);
            previous = index;
        }
        return indices;
    }

    private static <Req, Resp> MethodDescriptor<Req, Resp> unary(String method,
            MethodDescriptor.Marshaller<Req> request, MethodDescriptor.Marshaller<Resp> response) {
        return MethodDescriptor.<Req, Resp>newBuilder()
                .setType(MethodDescriptor.MethodType.UNARY)
                .setFullMethodName(MethodDescriptor.generateFullMethodName(SERVICE_NAME, method))
                .setRequestMarshaller(request)
                .setResponseMarshaller(response)
                .build();
    }

    private interface Encoder<T> {
        void write(DataOutputStream out, T value) throws IOException;
    }

    private interface Decoder<T> {
        T read(DataInputStream in) throws IOException;
    }

    private static <T> MethodDescriptor.Marshaller<T> marshaller(Encoder<T> encoder, Decoder<T> decoder) {
        return new MethodDescriptor.Marshaller<T>() {
            @Override
            public InputStream stream(T value) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                try (DataOutputStream out = new DataOutputStream(bytes)) {
                    encoder.write(out, value);
                } catch (IOException e) {
                    throw Status.INTERNAL.withDescription("Cannot encode participant RPC message")
                            .withCause(e).asRuntimeException();
                }
                return new ByteArrayInputStream(bytes.toByteArray());
            }

            @Override
            public T parse(InputStream stream) {
                DataInputStream in = new DataInputStream(stream);
                try {
                    T value = decoder.read(in);
                    if (in.read() != -1) {
                        throw new IOException("Unexpected trailing bytes");
                    }
                    return value;
                } catch (IOException e) {
                    throw Status.INTERNAL.withDescription("Malformed participant RPC message")
                            .withCause(e).asRuntimeException();
                }
            }
        };
    }
}

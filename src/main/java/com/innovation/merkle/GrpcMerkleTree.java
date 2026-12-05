package com.innovation.merkle;

import com.innovation.model.MerkleNode;
import com.innovation.model.MerkleTreeException;
import com.innovation.util.MerkleTreeUtil;

import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

public final class GrpcMerkleTree<T> implements MerkleTree<T> {
    private final List<GrpcNodeRpc.Endpoint> endpoints;
    private final UUID treeId;

    private GrpcMerkleTree(List<GrpcNodeRpc.Endpoint> endpoints, UUID treeId) {
        this.endpoints = endpoints;
        this.treeId = treeId;
    }

    public static <T> GrpcMerkleTree<T> build(List<String> endpoints, List<T> keys)
            throws MerkleTreeException {
        return build(endpoints, keys, null);
    }

    public static <T> GrpcMerkleTree<T> build(List<String> endpoints, List<T> keys,
                                              Comparator<T> comparator) throws MerkleTreeException {
        if (keys.isEmpty()) {
            throw new MerkleTreeException("Tree can't be constructed without any elements");
        }
        T first = keys.get(0);
        if (first == null || !MerkleTreeUtil.isWrapperClass(first)) {
            throw new MerkleTreeException("Unsupported key type");
        }
        List<GrpcNodeRpc.Endpoint> workers = GrpcNodeRpc.parseEndpoints(endpoints);
        // Like the in-memory builder, supported keys always use natural order.
        keys.sort(null);
        UUID treeId = UUID.randomUUID();
        try (GrpcNodeRpc.Session session = new GrpcNodeRpc.Session(workers, treeId)) {
            buildNodes(session, keys.iterator(), keys.size(), GrpcNodeRpc.ROOT);
            session.commit();
        }
        return new GrpcMerkleTree<>(workers, treeId);
    }

    public static <T> GrpcMerkleTree<T> open(List<String> endpoints, String treeReference) {
        List<GrpcNodeRpc.Endpoint> workers = GrpcNodeRpc.parseEndpoints(endpoints);
        UUID treeId = UUID.fromString(treeReference);
        try (GrpcNodeRpc.Session session = new GrpcNodeRpc.Session(workers, treeId)) {
            session.resolve();
        }
        return new GrpcMerkleTree<>(workers, treeId);
    }

    public String getTreeReference() {
        return treeId.toString();
    }

    private static byte[] buildNodes(GrpcNodeRpc.Session session, Iterator<?> keys,
                                     int size, String position) {
        boolean branch = size > 1;
        byte[] digest;
        if (branch) {
            int split = size / 2;
            byte[] left = buildNodes(session, keys, split, position + 'L');
            byte[] right = buildNodes(session, keys, size - split, position + 'R');
            digest = session.computeParent(position, left, right);
        } else {
            digest = session.computeLeaf(position, MerkleTreeSupport.serialize(keys.next()));
        }
        session.put(position, new GrpcNodeRpc.NodeRecord(branch, digest));
        return digest;
    }

    @Override
    public MerkleNode getNode() {
        try (GrpcNodeRpc.Session session = new GrpcNodeRpc.Session(endpoints, treeId)) {
            return readNodes(session, GrpcNodeRpc.ROOT);
        }
    }

    private static MerkleNode readNodes(GrpcNodeRpc.Session session, String position) {
        GrpcNodeRpc.NodeRecord record = session.read(position);
        MerkleNode left = null;
        MerkleNode right = null;
        if (record.isBranch()) {
            left = readNodes(session, position + 'L');
            right = readNodes(session, position + 'R');
        }
        return new MerkleNode().buildNode(record.digest(), left, right);
    }

    @Override
    public MerkleNode reconstruct(List<T> objectList) {
        return MerkleTreeSupport.reconstruct(objectList);
    }

    @Override
    public boolean isIdentical(MerkleTree tree) {
        return MerkleTreeSupport.isIdentical(getNode(), tree.getNode());
    }

    @Override
    public void prettyPrintTree() {
        StringBuilder output = new StringBuilder();
        MerkleTreeSupport.traversePreOrder(output, "", "", getNode());
        System.out.println(output);
    }
}

package com.innovation.merkle;

import com.innovation.model.MerkleNode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;

final class MerkleTreeSupport {
    private MerkleTreeSupport() {
    }

    static byte[] serialize(Object key) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(key);
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not serialize Merkle tree key", e);
        }
    }

    static byte[] hashLeaf(byte[] serializedKey) {
        return sha256().digest(serializedKey);
    }

    static byte[] hashParent(byte[] left, byte[] right) {
        MessageDigest digest = sha256();
        digest.update(left);
        return digest.digest(right);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    static MerkleNode reconstruct(List<?> keys) {
        return reconstruct(keys.iterator(), keys.size());
    }

    private static MerkleNode reconstruct(Iterator<?> keys, int size) {
        if (size == 0) {
            return null;
        }
        if (size == 1) {
            return new MerkleNode().buildNode(hashLeaf(serialize(keys.next())), null, null);
        }
        int split = size / 2;
        MerkleNode left = reconstruct(keys, split);
        MerkleNode right = reconstruct(keys, size - split);
        return new MerkleNode().buildNode(hashParent(left.getValue(), right.getValue()), left, right);
    }

    static boolean isIdentical(MerkleNode first, MerkleNode second) {
        if (first == null || second == null) {
            return first == second;
        }
        return Arrays.equals(first.getValue(), second.getValue())
                && isIdentical(first.getLeftChild(), second.getLeftChild())
                && isIdentical(first.getRightChild(), second.getRightChild());
    }

    static void traversePreOrder(StringBuilder output, String padding, String pointer, MerkleNode node) {
        if (node == null) {
            return;
        }
        output.append(padding).append(pointer).append(Arrays.toString(node.getValue())).append('\n');
        String childPadding = padding + "│  ";
        MerkleNode right = node.getRightChild();
        traversePreOrder(output, childPadding, right == null ? "└──" : "├──", node.getLeftChild());
        traversePreOrder(output, childPadding, "└──", right);
    }
}

package com.innovation.merkle;

import com.innovation.model.MerkleNode;
import com.innovation.util.MerkleTreeUtil;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

final class MerkleTreeOperations {
    private MerkleTreeOperations() {
    }

    static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    static byte[] serialize(Object object) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(object);
            out.flush();
            return bytes.toByteArray();
        }
    }

    static MerkleNode parent(MerkleNode left, MerkleNode right) {
        byte[] digest = sha256(MerkleTreeUtil.concat(left.getValue(), right.getValue()));
        return new MerkleNode().buildNode(digest, left, right);
    }

    static boolean sameNodes(MerkleNode left, MerkleNode right) {
        if (left == null || right == null) {
            return left == right;
        }
        return Arrays.equals(left.getValue(), right.getValue())
                && sameNodes(left.getLeftChild(), right.getLeftChild())
                && sameNodes(left.getRightChild(), right.getRightChild());
    }

    static void traversePreOrder(StringBuilder output, String padding, String pointer, MerkleNode node) {
        if (node == null) {
            return;
        }
        output.append(padding).append(pointer).append(node.getValue()).append('\n');
        String childPadding = padding + "│  ";
        String leftPointer = node.getRightChild() == null ? "└──" : "├──";
        traversePreOrder(output, childPadding, leftPointer, node.getLeftChild());
        traversePreOrder(output, childPadding, "└──", node.getRightChild());
    }
}

package com.innovation.merkle;

import com.innovation.model.MerkleNode;
import com.innovation.model.MerkleTreeException;
import com.innovation.util.MerkleTreeUtil;

import java.util.Comparator;
import java.util.List;

public class MemoryBasedMerkleTree<T> implements MerkleTree {
    List<T> objectList;
    Comparator<T> comparator;
    MerkleNode node;

    MemoryBasedMerkleTree(Builder<T> builder) throws MerkleTreeException {
        this.objectList = builder.objectList;
        this.comparator = builder.comparator;
        validate(this);
        this.objectList.sort(null);
        this.node = MerkleTreeSupport.reconstruct(this.objectList);
    }

    @Override
    public boolean isIdentical(MerkleTree tree) {
        return MerkleTreeSupport.isIdentical(this.node, tree.getNode());
    }

    public static class Builder<T> {
        List<T> objectList;
        Comparator<T> comparator;

        private Builder() {
        }

        public static Builder create() {
            return new Builder<>();
        }

        public Builder<T> keySpaces(List<T> objectList) {
            this.objectList = objectList;
            return this;
        }

        public Builder<T> comparator(Comparator<T> comparator) {
            this.comparator = comparator;
            return this;
        }

        public MemoryBasedMerkleTree build() throws MerkleTreeException {
            return new MemoryBasedMerkleTree<>(this);
        }
    }

    public boolean validate(MemoryBasedMerkleTree obj) throws MerkleTreeException {
        if (obj.objectList.isEmpty()) {
            throw new MerkleTreeException("Tree can't be constructed without any elements");
        }
        T curObj = objectList.get(0);
        if (curObj == null || !MerkleTreeUtil.isWrapperClass(curObj)) {
            throw new MerkleTreeException("Please set comparator property for the custom object");
        }
        return true;
    }

    @Override
    public MerkleNode reconstruct(List objectList) {
        return MerkleTreeSupport.reconstruct(objectList);
    }

    @Override
    public MerkleNode getNode() {
        return node;
    }

    @Override
    public void prettyPrintTree() {
        StringBuilder output = new StringBuilder();
        traversePreOrder(output, "", "", this.node);
        System.out.println(output);
    }

    public void traversePreOrder(StringBuilder sb, String padding, String pointer, MerkleNode node) {
        MerkleTreeSupport.traversePreOrder(sb, padding, pointer, node);
    }
}

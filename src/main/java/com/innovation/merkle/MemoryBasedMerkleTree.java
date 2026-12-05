package com.innovation.merkle;

import com.innovation.model.MerkleNode;
import com.innovation.model.MerkleTreeException;
import com.innovation.util.MerkleTreeUtil;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class MemoryBasedMerkleTree<T> implements MerkleTree {

    List<T> objectList;
    Comparator<T> comparator;
    MerkleNode node = null;

    MemoryBasedMerkleTree(Builder builder) throws MerkleTreeException {
        this.objectList = builder.objectList;
        this.comparator = builder.comparator;
        validate(this);
        this.node = constructMerkleTree();
    }

    @Override
    public boolean isIdentical(MerkleTree tree) {
        return MerkleTreeOperations.sameNodes(this.node, tree.getNode());
    }

    public static class Builder<T> {
        List<T> objectList;
        Comparator<T> comparator;
        private Builder() {};
        public static Builder create(){
            return new Builder();
        }

        public Builder<T> keySpaces(List<T> objectList){
            this.objectList = objectList;
            return this;
        }

        public Builder<T> comparator(Comparator<T> comparator){
            this.comparator = comparator;
            return this;
        }
        public MemoryBasedMerkleTree build() throws MerkleTreeException {
            return new MemoryBasedMerkleTree(this);
        }
    }

    public boolean validate(MemoryBasedMerkleTree obj) throws MerkleTreeException {
        if(obj.objectList.size() < 1){
            throw new MerkleTreeException("Tree can't be constructed without any elements");
        }
        T curObj = objectList.get(0);
        if(!curObj.getClass().isPrimitive() && !MerkleTreeUtil.isWrapperClass(curObj)){
            throw new MerkleTreeException("Please set comparator property for the custom object");
        }
        return true;
    }

    private MerkleNode constructMerkleTree(){
        T obj = this.objectList.get(0);
        if(obj instanceof String){
            Collections.sort((List<String>)this.objectList);
        }else if(obj instanceof Short){
            Collections.sort((List<Short>)this.objectList);
        }else if(obj instanceof Boolean){
            Collections.sort((List<Boolean>)this.objectList);
        }else if(obj instanceof Character) {
            Collections.sort((List<Character>)this.objectList);
        }else if(obj instanceof Integer){
            Collections.sort((List<Integer>)this.objectList);
        }else if(obj instanceof Long){
            Collections.sort((List<Long>)this.objectList);
        }else if(obj instanceof BigDecimal){
            Collections.sort((List<BigDecimal>)this.objectList);
        }else if(obj instanceof Double){
            Collections.sort((List<Double>)this.objectList);
        }else{
            Collections.sort(this.objectList, this.comparator);
        }
        return buildNodes(this.objectList);
    }

    private MerkleNode buildNodes(List<T> objectList){
        if(objectList.size() == 0){
            return null;
        }
        if(objectList.size() == 1){
            byte[] digest = MerkleTreeOperations.sha256(serialize(objectList.get(0)));
            return new MerkleNode().buildNode(digest, null, null);
        }
        int segment = objectList.size()/2;
        MerkleNode left = buildNodes(objectList.subList(0, segment));
        MerkleNode right = buildNodes(objectList.subList(segment, objectList.size()));
        return MerkleTreeOperations.parent(left, right);
    }

    @Override
    public MerkleNode reconstruct(List objectList) {
        return buildNodes(objectList);
    }

    private static byte[] serialize(Object object) {
        try {
            return MerkleTreeOperations.serialize(object);
        } catch (IOException e) {
            e.printStackTrace();
            return null;
        }
    }

    @Override
    public MerkleNode getNode() {
        return node;
    }

    @Override
    public void prettyPrintTree() {
        StringBuilder stringBuilder = new StringBuilder();
        traversePreOrder(stringBuilder, "", "", this.node);
        System.out.println(stringBuilder);
    }

    public void traversePreOrder(StringBuilder sb, String padding, String pointer, MerkleNode node) {
        MerkleTreeOperations.traversePreOrder(sb, padding, pointer, node);
    }
}

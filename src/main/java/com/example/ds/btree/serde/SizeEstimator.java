package com.example.ds.btree.serde;

import com.example.ds.btree.node.InternalNode;
import com.example.ds.btree.node.LeafNode;
import com.example.ds.btree.node.Node;
import java.util.List;

public final class SizeEstimator {
  static final int NODE_HEADER_SIZE_BYTES = Byte.BYTES + Long.BYTES + Integer.BYTES;

  public int sizeOf(Node node) {
    return switch (node) {
      case LeafNode leafNode -> leafSize(leafNode);
      case InternalNode internalNode -> internalSize(internalNode);
    };
  }

  public int leafSize(LeafNode node) {
    int size = NODE_HEADER_SIZE_BYTES;
    List<byte[]> keys = node.keys();
    List<byte[]> values = node.values();

    for (int i = 0; i < keys.size(); i++) {
      size += Integer.BYTES + keys.get(i).length;
      size += Integer.BYTES + values.get(i).length;
    }

    return size;
  }

  public int internalSize(InternalNode node) {
    int size = NODE_HEADER_SIZE_BYTES;

    for (byte[] key : node.keys()) {
      size += Integer.BYTES + key.length;
    }

    size += Long.BYTES * node.childPageIds().size();
    return size;
  }

  public boolean fits(Node node, int pageSize) {
    return sizeOf(node) <= pageSize;
  }
}

package com.example.ds.btree.serde;

import com.example.ds.btree.BTreeException;
import com.example.ds.btree.BTreeOptions;
import com.example.ds.btree.BTreePreconditions;
import com.example.ds.btree.node.InternalNode;
import com.example.ds.btree.node.LeafNode;
import com.example.ds.btree.node.Node;
import com.example.ds.btree.page.PageType;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;

public final class NodeCodec {
  private final SizeEstimator sizeEstimator;
  private final LeafNodeCodec leafNodeCodec;
  private final InternalNodeCodec internalNodeCodec;

  public NodeCodec() {
    this(new SizeEstimator(), new LeafNodeCodec(), new InternalNodeCodec());
  }

  NodeCodec(
      SizeEstimator sizeEstimator, LeafNodeCodec leafNodeCodec, InternalNodeCodec internalNodeCodec) {
    this.sizeEstimator = BTreePreconditions.requireNonNull(sizeEstimator, "sizeEstimator");
    this.leafNodeCodec = BTreePreconditions.requireNonNull(leafNodeCodec, "leafNodeCodec");
    this.internalNodeCodec = BTreePreconditions.requireNonNull(internalNodeCodec, "internalNodeCodec");
  }

  public ByteBuffer encode(Node node, BTreeOptions options) {
    BTreePreconditions.requireNonNull(node, "node");
    BTreePreconditions.requireNonNull(options, "options");

    int serializedSize = sizeEstimator.sizeOf(node);
    if (serializedSize > options.pageSize()) {
      throw new BTreeException(
          "Serialized node size "
              + serializedSize
              + " exceeds page size "
              + options.pageSize());
    }

    ByteBuffer page = ByteBuffer.allocate(options.pageSize()).order(options.byteOrder());
    switch (node) {
      case LeafNode leafNode -> leafNodeCodec.encode(leafNode, page);
      case InternalNode internalNode -> internalNodeCodec.encode(internalNode, page);
    }

    // Return a full page buffer ready to be copied from byte 0, including zero-filled unused bytes.
    page.position(0);
    return page;
  }

  public Node decode(ByteBuffer page, BTreeOptions options) {
    return decode(page, options, -1);
  }

  public Node decode(ByteBuffer page, BTreeOptions options, long expectedPageId) {
    BTreePreconditions.requireNonNull(page, "page");
    BTreePreconditions.requireNonNull(options, "options");

    ByteBuffer input = page.asReadOnlyBuffer().order(options.byteOrder());
    if (input.capacity() != options.pageSize()) {
      throw new BTreeException(
          "Node page buffer size "
              + input.capacity()
              + " does not match configured page size "
              + options.pageSize());
    }

    try {
      PageType pageType = PageType.fromMarker(input.get());
      long pageId = input.getLong();
      if (expectedPageId > 0 && pageId != expectedPageId) {
        throw new BTreeException(
            "Page id mismatch: expected " + expectedPageId + " but found " + pageId);
      }

      int keyCount = input.getInt();
      if (keyCount < 0) {
        throw new BTreeException("Node key count must be non-negative");
      }

      return switch (pageType) {
        case LEAF -> leafNodeCodec.decode(input, pageId, keyCount);
        case INTERNAL -> internalNodeCodec.decode(input, pageId, keyCount);
        case HEADER, FREE_LIST ->
            throw new BTreeException("Expected B-tree node page but found " + pageType);
      };
    } catch (BufferUnderflowException e) {
      throw new BTreeException("Malformed node page", e);
    } catch (IllegalArgumentException e) {
      throw new BTreeException("Malformed node page: " + e.getMessage(), e);
    }
  }
}

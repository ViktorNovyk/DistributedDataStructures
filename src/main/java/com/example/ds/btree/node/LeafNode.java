package com.example.ds.btree.node;

import com.example.ds.btree.BTreePreconditions;
import com.example.ds.btree.page.PageType;
import java.util.List;
import java.util.Objects;

public final class LeafNode implements Node {
  private final long pageId;
  private final List<byte[]> keys;
  private final List<byte[]> values;

  public LeafNode(long pageId, List<byte[]> keys, List<byte[]> values) {
    BTreePreconditions.requirePositive(pageId, "pageId");
    BTreePreconditions.requireNonNull(keys, "keys");
    BTreePreconditions.requireNonNull(values, "values");
    if (keys.size() != values.size()) {
      throw new IllegalArgumentException("leaf key count must match value count");
    }

    this.pageId = pageId;
    this.keys = NodeArrays.immutableDeepCopy(keys, "keys");
    this.values = NodeArrays.immutableDeepCopy(values, "values");
  }

  @Override
  public long pageId() {
    return pageId;
  }

  @Override
  public PageType type() {
    return PageType.LEAF;
  }

  public List<byte[]> keys() {
    return NodeArrays.deepCopy(keys);
  }

  public List<byte[]> values() {
    return NodeArrays.deepCopy(values);
  }

  public int keyCount() {
    return keys.size();
  }
}

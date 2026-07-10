package com.example.ds.btree.node;

import com.example.ds.btree.BTreePreconditions;
import com.example.ds.btree.page.PageType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public final class InternalNode implements Node {
  private final long pageId;
  private final List<byte[]> keys;
  private final List<Long> childPageIds;

  public InternalNode(long pageId, List<byte[]> keys, List<Long> childPageIds) {
    BTreePreconditions.requirePositive(pageId, "pageId");
    BTreePreconditions.requireNonNull(keys, "keys");
    BTreePreconditions.requireNonNull(childPageIds, "childPageIds");
    if (childPageIds.size() != keys.size() + 1) {
      throw new IllegalArgumentException("internal child count must equal key count plus one");
    }

    this.pageId = pageId;
    this.keys = NodeArrays.immutableDeepCopy(keys, "keys");
    this.childPageIds = immutableChildPageIds(childPageIds);
  }

  @Override
  public long pageId() {
    return pageId;
  }

  @Override
  public PageType type() {
    return PageType.INTERNAL;
  }

  public List<byte[]> keys() {
    return NodeArrays.deepCopy(keys);
  }

  public List<Long> childPageIds() {
    return childPageIds;
  }

  public int keyCount() {
    return keys.size();
  }

  private static List<Long> immutableChildPageIds(List<Long> childPageIds) {
    List<Long> copied = new ArrayList<>(childPageIds.size());
    for (int i = 0; i < childPageIds.size(); i++) {
      Long childPageId =
          BTreePreconditions.requireNonNull(childPageIds.get(i), "childPageIds[" + i + "]");
      BTreePreconditions.requirePositive(childPageId, "childPageIds[" + i + "]");
      copied.add(childPageId);
    }
    return Collections.unmodifiableList(copied);
  }
}

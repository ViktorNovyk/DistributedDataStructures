package com.example.ds.btree;

import java.nio.ByteOrder;
import java.util.Objects;

public record BTreeOptions(int pageSize, ByteOrder byteOrder, long nullPageId) {
  public static final int DEFAULT_PAGE_SIZE = 4096;
  public static final long DEFAULT_NULL_PAGE_ID = 0L;

  private static final int MIN_PAGE_SIZE = 128;

  public BTreeOptions {
    BTreePreconditions.requireNonNull(byteOrder, "byteOrder");

    if (pageSize < MIN_PAGE_SIZE) {
      throw new IllegalArgumentException(
          "pageSize must be at least " + MIN_PAGE_SIZE + " bytes");
    }
    BTreePreconditions.requireNonNegative(nullPageId, "nullPageId");
  }

  public static BTreeOptions defaults() {
    return new BTreeOptions(
        DEFAULT_PAGE_SIZE,
        ByteOrder.BIG_ENDIAN,
        DEFAULT_NULL_PAGE_ID);
  }
}

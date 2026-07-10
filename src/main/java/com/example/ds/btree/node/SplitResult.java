package com.example.ds.btree.node;

import com.example.ds.btree.BTreePreconditions;
import java.util.Arrays;

public record SplitResult(byte[] separatorKey, long leftPageId, long rightPageId) {
  public SplitResult {
    BTreePreconditions.requireNonNull(separatorKey, "separatorKey");
    BTreePreconditions.requirePositive(leftPageId, "leftPageId");
    BTreePreconditions.requirePositive(rightPageId, "rightPageId");
    separatorKey = Arrays.copyOf(separatorKey, separatorKey.length);
  }

  @Override
  public byte[] separatorKey() {
    return Arrays.copyOf(separatorKey, separatorKey.length);
  }
}

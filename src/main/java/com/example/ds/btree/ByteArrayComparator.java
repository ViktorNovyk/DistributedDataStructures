package com.example.ds.btree;

import java.util.Comparator;
import java.util.Objects;

public final class ByteArrayComparator implements Comparator<byte[]> {
  public static final ByteArrayComparator INSTANCE = new ByteArrayComparator();

  private ByteArrayComparator() {}

  @Override
  public int compare(byte[] left, byte[] right) {
    BTreePreconditions.requireNonNull(left, "left");
    BTreePreconditions.requireNonNull(right, "right");

    int sharedLength = Math.min(left.length, right.length);
    for (int i = 0; i < sharedLength; i++) {
      int leftByte = Byte.toUnsignedInt(left[i]);
      int rightByte = Byte.toUnsignedInt(right[i]);
      if (leftByte != rightByte) {
        return Integer.compare(leftByte, rightByte);
      }
    }

    return Integer.compare(left.length, right.length);
  }
}

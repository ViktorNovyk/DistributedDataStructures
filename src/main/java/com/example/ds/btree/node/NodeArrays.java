package com.example.ds.btree.node;

import com.example.ds.btree.BTreePreconditions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class NodeArrays {
  private NodeArrays() {}

  static List<byte[]> immutableDeepCopy(List<byte[]> arrays, String name) {
    List<byte[]> copied = new ArrayList<>(arrays.size());
    for (int i = 0; i < arrays.size(); i++) {
      byte[] array = BTreePreconditions.requireNonNull(arrays.get(i), name + "[" + i + "]");
      copied.add(Arrays.copyOf(array, array.length));
    }
    return Collections.unmodifiableList(copied);
  }

  static List<byte[]> deepCopy(List<byte[]> arrays) {
    List<byte[]> copied = new ArrayList<>(arrays.size());
    for (byte[] array : arrays) {
      copied.add(Arrays.copyOf(array, array.length));
    }
    return Collections.unmodifiableList(copied);
  }
}

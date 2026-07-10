package com.example.ds.btree.page;

import com.example.ds.btree.BTreePreconditions;

public record Header(long rootPageId, long freeListHead, long filePageCount, int pageSize) {
  public Header {
    BTreePreconditions.requireNonNegative(rootPageId, "rootPageId");
    BTreePreconditions.requireNonNegative(freeListHead, "freeListHead");
    BTreePreconditions.requireNonNegative(filePageCount, "filePageCount");
    BTreePreconditions.requirePositive(pageSize, "pageSize");
  }
}

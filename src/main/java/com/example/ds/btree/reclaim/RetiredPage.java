package com.example.ds.btree.reclaim;

import com.example.ds.btree.BTreePreconditions;

public record RetiredPage(long pageId, long retireEpoch) {
  public RetiredPage {
    BTreePreconditions.requirePositive(pageId, "pageId");
    BTreePreconditions.requireNonNegative(retireEpoch, "retireEpoch");
  }
}

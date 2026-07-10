package com.example.ds.btree.page;

import com.example.ds.btree.BTreePreconditions;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public record FreeListPage(long pageId, long nextPageId, List<Long> freePageIds) {
  public FreeListPage {
    BTreePreconditions.requirePositive(pageId, "pageId");
    BTreePreconditions.requireNonNegative(nextPageId, "nextPageId");
    BTreePreconditions.requireNonNull(freePageIds, "freePageIds");

    List<Long> copied = new ArrayList<>(freePageIds.size());
    for (int i = 0; i < freePageIds.size(); i++) {
      Long freePageId =
          BTreePreconditions.requireNonNull(freePageIds.get(i), "freePageIds[" + i + "]");
      BTreePreconditions.requirePositive(freePageId, "freePageIds[" + i + "]");
      if (freePageId == pageId) {
        throw new IllegalArgumentException("free-list page must not contain its own page id");
      }
      copied.add(freePageId);
    }
    freePageIds = Collections.unmodifiableList(copied);
  }
}

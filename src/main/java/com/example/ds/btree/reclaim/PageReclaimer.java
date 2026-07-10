package com.example.ds.btree.reclaim;

import com.example.ds.btree.BTreePreconditions;
import com.example.ds.btree.page.PageAllocator;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class PageReclaimer {
  private final PageAllocator pageAllocator;
  private final ArrayDeque<RetiredPage> retiredPages = new ArrayDeque<>();

  public PageReclaimer(PageAllocator pageAllocator) {
    this.pageAllocator = BTreePreconditions.requireNonNull(pageAllocator, "pageAllocator");
  }

  public void retirePages(List<Long> pageIds, long retireEpoch) {
    BTreePreconditions.requireNonNull(pageIds, "pageIds");
    for (long pageId : pageIds) {
      retiredPages.addLast(new RetiredPage(pageId, retireEpoch));
    }
  }

  public List<RetiredPage> pendingRetiredPages() {
    return List.copyOf(retiredPages);
  }

  public int reclaimSafePages(long minimumActiveReaderEpoch) {
    int reclaimed = 0;
    while (!retiredPages.isEmpty()
        && retiredPages.peekFirst().retireEpoch() < minimumActiveReaderEpoch) {
      RetiredPage retiredPage = retiredPages.removeFirst();
      pageAllocator.releasePage(retiredPage.pageId());
      reclaimed++;
    }
    return reclaimed;
  }

  public int reclaimAll() {
    int reclaimed = 0;
    List<RetiredPage> pagesToRelease = new ArrayList<>(retiredPages);
    retiredPages.clear();
    for (RetiredPage retiredPage : pagesToRelease) {
      pageAllocator.releasePage(retiredPage.pageId());
      reclaimed++;
    }
    return reclaimed;
  }
}

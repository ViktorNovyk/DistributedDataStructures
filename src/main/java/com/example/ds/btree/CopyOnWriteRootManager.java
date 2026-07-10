package com.example.ds.btree;

import com.example.ds.btree.node.InternalNode;
import com.example.ds.btree.node.SplitResult;
import com.example.ds.btree.page.PageAllocator;
import com.example.ds.btree.page.PageStore;
import com.example.ds.btree.reclaim.PageReclaimer;
import com.example.ds.btree.reclaim.RetiredPage;
import com.example.ds.btree.reclaim.SnapshotRegistry;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class CopyOnWriteRootManager {
  private static final Logger log = LoggerFactory.getLogger(CopyOnWriteRootManager.class);

  private final PageStore pageStore;
  private final NodePageRepository nodePages;
  private final PageAllocator pageAllocator;
  private final PageReclaimer pageReclaimer;
  private final SnapshotRegistry snapshotRegistry;
  private final AtomicLong currentRootPageId;
  private volatile List<Long> lastRetiredPageIds = List.of();

  CopyOnWriteRootManager(
      PageStore pageStore,
      NodePageRepository nodePages,
      PageAllocator pageAllocator,
      PageReclaimer pageReclaimer,
      SnapshotRegistry snapshotRegistry,
      long initialRootPageId) {
    this.pageStore = BTreePreconditions.requireNonNull(pageStore, "pageStore");
    this.nodePages = BTreePreconditions.requireNonNull(nodePages, "nodePages");
    this.pageAllocator = BTreePreconditions.requireNonNull(pageAllocator, "pageAllocator");
    this.pageReclaimer = BTreePreconditions.requireNonNull(pageReclaimer, "pageReclaimer");
    this.snapshotRegistry = BTreePreconditions.requireNonNull(snapshotRegistry, "snapshotRegistry");
    this.currentRootPageId = new AtomicLong(initialRootPageId);
  }

  long currentRootPageId() {
    return currentRootPageId.get();
  }

  void commit(CopyOnWriteInserter.InsertResult insertResult) {
    switch (insertResult) {
      case CopyOnWriteInserter.Replaced replaced -> {
        log.debug("Committing copied root page {}", replaced.pageId());
        publishRoot(replaced.pageId(), pageStore.readPage(replaced.pageId()));
        retireCommittedPages(replaced.retiredPageIds());
      }
      case CopyOnWriteInserter.Split split -> {
        SplitResult splitResult = split.result();
        long newRootPageId = pageAllocator.allocatePage();
        InternalNode newRoot =
            new InternalNode(
                newRootPageId,
                List.of(splitResult.separatorKey()),
                List.of(splitResult.leftPageId(), splitResult.rightPageId()));
        log.info(
            "Creating new root page {} with separator {}, left page {}, right page {}",
            newRootPageId,
            BTreeLog.key(splitResult.separatorKey()),
            splitResult.leftPageId(),
            splitResult.rightPageId());
        publishRoot(newRootPageId, nodePages.encode(newRoot));
        retireCommittedPages(split.retiredPageIds());
      }
    }
  }

  List<Long> lastRetiredPageIds() {
    return lastRetiredPageIds;
  }

  List<RetiredPage> pendingRetiredPages() {
    return pageReclaimer.pendingRetiredPages();
  }

  private void publishRoot(long rootPageId, ByteBuffer rootPage) {
    long oldRootPageId = currentRootPageId.get();
    // Commit order matters for copy-on-write publication: write every page needed by the new
    // version first, then update the persisted root id, and only then expose the root in memory.
    // Readers that race with this method keep using oldRootPageId until currentRootPageId changes.
    pageStore.writePage(rootPageId, rootPage);
    // R2.2 publication point: the persisted version switch is represented as one root-page-id
    // update in the header metadata.
    pageStore.writeRootPageId(rootPageId);
    currentRootPageId.set(rootPageId);
    log.info("Published root page {}, replacing root page {}", rootPageId, oldRootPageId);
  }

  private void retireCommittedPages(List<Long> retiredPageIds) {
    lastRetiredPageIds = List.copyOf(retiredPageIds);
    long retireEpoch = snapshotRegistry.advanceEpoch();
    log.debug("Retiring pages {} at epoch {}", retiredPageIds, retireEpoch);
    pageReclaimer.retirePages(retiredPageIds, retireEpoch);
    pageReclaimer.reclaimSafePages(snapshotRegistry.minimumActiveReaderEpoch());
  }
}

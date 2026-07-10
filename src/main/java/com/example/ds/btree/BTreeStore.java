package com.example.ds.btree;

import com.example.ds.btree.node.InternalNode;
import com.example.ds.btree.node.LeafNode;
import com.example.ds.btree.node.Node;
import com.example.ds.btree.page.Header;
import com.example.ds.btree.page.PageAllocator;
import com.example.ds.btree.page.PageStore;
import com.example.ds.btree.reclaim.PageReclaimer;
import com.example.ds.btree.reclaim.RetiredPage;
import com.example.ds.btree.reclaim.SnapshotRegistry;
import com.example.ds.btree.serde.NodeCodec;
import com.example.ds.btree.serde.SizeEstimator;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class BTreeStore implements AutoCloseable {
  private static final Logger log = LoggerFactory.getLogger(BTreeStore.class);

  private final PageStore pageStore;
  private final NodePageRepository nodePages;
  private final CopyOnWriteInserter copyOnWriteInserter;
  private final CopyOnWriteRootManager copyOnWriteRootManager;
  private final PageReclaimer pageReclaimer;
  private final SnapshotRegistry snapshotRegistry;
  private final ReentrantLock writerLock = new ReentrantLock();

  public BTreeStore(PageStore pageStore, BTreeOptions options) {
    this(pageStore, options, new NodeCodec(), new SizeEstimator(), new PageAllocator(pageStore, options));
  }

  BTreeStore(
      PageStore pageStore,
      BTreeOptions options,
      NodeCodec nodeCodec,
      SizeEstimator sizeEstimator,
      PageAllocator pageAllocator) {
    this(
        pageStore,
        options,
        nodeCodec,
        sizeEstimator,
        pageAllocator,
        new LeafNodeSplitter(
            options,
            pageAllocator,
            new NodePageRepository(pageStore, options, nodeCodec),
            sizeEstimator),
        new PageReclaimer(pageAllocator),
        new SnapshotRegistry());
  }

  BTreeStore(
      PageStore pageStore,
      BTreeOptions options,
      NodeCodec nodeCodec,
      SizeEstimator sizeEstimator,
      PageAllocator pageAllocator,
      LeafNodeSplitter leafNodeSplitter,
      PageReclaimer pageReclaimer,
      SnapshotRegistry snapshotRegistry) {
    this.pageStore = BTreePreconditions.requireNonNull(pageStore, "pageStore");
    BTreePreconditions.requireNonNull(options, "options");
    this.nodePages =
        new NodePageRepository(
            pageStore, options, BTreePreconditions.requireNonNull(nodeCodec, "nodeCodec"));
    BTreePreconditions.requireNonNull(sizeEstimator, "sizeEstimator");
    BTreePreconditions.requireNonNull(pageAllocator, "pageAllocator");
    BTreePreconditions.requireNonNull(leafNodeSplitter, "leafNodeSplitter");
    InternalNodeSplitter internalNodeSplitter =
        new InternalNodeSplitter(options, pageAllocator, nodePages, sizeEstimator);
    this.copyOnWriteInserter =
        new CopyOnWriteInserter(
            options,
            sizeEstimator,
            pageAllocator,
            leafNodeSplitter,
            internalNodeSplitter,
            nodePages);
    this.pageReclaimer = BTreePreconditions.requireNonNull(pageReclaimer, "pageReclaimer");
    this.snapshotRegistry = BTreePreconditions.requireNonNull(snapshotRegistry, "snapshotRegistry");

    Header header = pageStore.readHeader();
    this.copyOnWriteRootManager =
        new CopyOnWriteRootManager(
            pageStore,
            nodePages,
            pageAllocator,
            pageReclaimer,
            snapshotRegistry,
            header.rootPageId());
  }

  public byte[] get(byte[] key) {
    BTreePreconditions.requireNonNull(key, "key");

    log.info("Reading key {}", BTreeLog.key(key));
    long readerId = snapshotRegistry.enter();
    try {
      long pageId = copyOnWriteRootManager.currentRootPageId();
      log.debug("Reader {} uses root page {}", readerId, pageId);
      while (true) {
        Node node = nodePages.read(pageId);
        switch (node) {
          case LeafNode leafNode -> {
            int keyIndex = BTreeSearch.findKeyIndex(leafNode.keys(), key);
            if (keyIndex < 0) {
              log.info("Read key {} missed in leaf page {}", BTreeLog.key(key), leafNode.pageId());
              return null;
            }
            byte[] value = leafNode.values().get(keyIndex);
            log.info(
                "Read key {} found in leaf page {} at index {}",
                BTreeLog.key(key),
                leafNode.pageId(),
                keyIndex);
            return Arrays.copyOf(value, value.length);
          }
          case InternalNode internalNode -> pageId = BTreeSearch.childPageId(internalNode, key);
        }
      }
    } finally {
      snapshotRegistry.exit(readerId);
    }
  }

  public void put(byte[] key, byte[] value) {
    BTreePreconditions.requireNonNull(key, "key");
    BTreePreconditions.requireNonNull(value, "value");

    log.info("Writing key {}", BTreeLog.key(key));
    byte[] keyCopy = Arrays.copyOf(key, key.length);
    byte[] valueCopy = Arrays.copyOf(value, value.length);

    writerLock.lock();
    try {
      pageReclaimer.reclaimSafePages(snapshotRegistry.minimumActiveReaderEpoch());
      long oldRootPageId = copyOnWriteRootManager.currentRootPageId();
      log.debug("Writer uses root page {}", oldRootPageId);
      Node root = nodePages.read(oldRootPageId);
      CopyOnWriteInserter.InsertResult insertResult =
          copyOnWriteInserter.insert(root, keyCopy, valueCopy);
      copyOnWriteRootManager.commit(insertResult);
      log.info("Finished writing key {}", BTreeLog.key(key));
    } finally {
      writerLock.unlock();
    }
  }

  @Override
  public void close() {
    pageStore.close();
  }

  List<Long> lastRetiredPageIds() {
    return copyOnWriteRootManager.lastRetiredPageIds();
  }

  List<RetiredPage> pendingRetiredPages() {
    return copyOnWriteRootManager.pendingRetiredPages();
  }
}

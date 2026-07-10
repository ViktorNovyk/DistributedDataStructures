package com.example.ds.btree;

import com.example.ds.btree.node.InternalNode;
import com.example.ds.btree.node.LeafNode;
import com.example.ds.btree.node.Node;
import com.example.ds.btree.node.SplitResult;
import com.example.ds.btree.page.PageAllocator;
import com.example.ds.btree.serde.SizeEstimator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class CopyOnWriteInserter {
  private static final Logger log = LoggerFactory.getLogger(CopyOnWriteInserter.class);

  private final BTreeOptions options;
  private final SizeEstimator sizeEstimator;
  private final PageAllocator pageAllocator;
  private final LeafNodeSplitter leafNodeSplitter;
  private final InternalNodeSplitter internalNodeSplitter;
  private final NodePageRepository nodePages;

  CopyOnWriteInserter(
      BTreeOptions options,
      SizeEstimator sizeEstimator,
      PageAllocator pageAllocator,
      LeafNodeSplitter leafNodeSplitter,
      InternalNodeSplitter internalNodeSplitter,
      NodePageRepository nodePages) {
    this.options = BTreePreconditions.requireNonNull(options, "options");
    this.sizeEstimator = BTreePreconditions.requireNonNull(sizeEstimator, "sizeEstimator");
    this.pageAllocator = BTreePreconditions.requireNonNull(pageAllocator, "pageAllocator");
    this.leafNodeSplitter = BTreePreconditions.requireNonNull(leafNodeSplitter, "leafNodeSplitter");
    this.internalNodeSplitter =
        BTreePreconditions.requireNonNull(internalNodeSplitter, "internalNodeSplitter");
    this.nodePages = BTreePreconditions.requireNonNull(nodePages, "nodePages");
  }

  InsertResult insert(Node node, byte[] keyCopy, byte[] valueCopy) {
    return switch (node) {
      case LeafNode leafNode -> insertIntoLeaf(leafNode, keyCopy, valueCopy);
      case InternalNode internalNode -> insertIntoInternal(internalNode, keyCopy, valueCopy);
    };
  }

  private InsertResult insertIntoLeaf(LeafNode leafNode, byte[] keyCopy, byte[] valueCopy) {
    LeafEdit editedLeaf = editLeaf(leafNode, keyCopy, valueCopy);
    if (editedLeaf.replacedExistingKey()) {
      log.debug(
          "Replacing key {} in leaf page {} at index {}",
          BTreeLog.key(keyCopy),
          leafNode.pageId(),
          editedLeaf.changedIndex());
    } else {
      log.debug(
          "Inserting key {} into leaf page {} at index {}",
          BTreeLog.key(keyCopy),
          leafNode.pageId(),
          editedLeaf.changedIndex());
    }

    LeafNode candidate = new LeafNode(leafNode.pageId(), editedLeaf.keys(), editedLeaf.values());
    if (sizeEstimator.fits(candidate, options.pageSize())) {
      long newPageId = pageAllocator.allocatePage();
      LeafNode newLeaf = new LeafNode(newPageId, editedLeaf.keys(), editedLeaf.values());
      nodePages.write(newPageId, newLeaf);
      log.debug(
          "Copied leaf page {} to page {} after editing key {}",
          leafNode.pageId(),
          newPageId,
          BTreeLog.key(keyCopy));
      return new Replaced(newPageId, List.of(leafNode.pageId()));
    }

    log.info(
        "Leaf page {} does not fit after editing key {}; splitting",
        leafNode.pageId(),
        BTreeLog.key(keyCopy));
    return new Split(
        leafNodeSplitter.split(editedLeaf.keys(), editedLeaf.values()), List.of(leafNode.pageId()));
  }

  private InsertResult insertIntoInternal(
      InternalNode internalNode, byte[] keyCopy, byte[] valueCopy) {
    int childIndex = BTreeSearch.findChildIndex(internalNode.keys(), keyCopy);
    long childPageId = internalNode.childPageIds().get(childIndex);
    log.debug(
        "Descending from internal page {} to child index {} page {} for key {}",
        internalNode.pageId(),
        childIndex,
        childPageId,
        BTreeLog.key(keyCopy));
    Node child = nodePages.read(childPageId);
    InsertResult childResult = insert(child, keyCopy, valueCopy);
    List<Long> retiredPageIds = new ArrayList<>(childResult.retiredPageIds());
    retiredPageIds.add(internalNode.pageId());

    List<byte[]> rootKeys = new ArrayList<>(internalNode.keys());
    List<Long> rootChildPageIds = new ArrayList<>(internalNode.childPageIds());

    switch (childResult) {
      case Replaced replaced -> {
        rootChildPageIds.set(childIndex, replaced.pageId());
        log.debug(
            "Updating internal page {} child index {} from page {} to copied page {}",
            internalNode.pageId(),
            childIndex,
            childPageId,
            replaced.pageId());
      }
      case Split split -> {
        SplitResult childSplit = split.result();
        rootKeys.add(childIndex, childSplit.separatorKey());
        rootChildPageIds.set(childIndex, childSplit.leftPageId());
        rootChildPageIds.add(childIndex + 1, childSplit.rightPageId());
        log.info(
            "Propagating split into internal page {} at child index {}; separator {}, left page {}, right page {}",
            internalNode.pageId(),
            childIndex,
            BTreeLog.key(childSplit.separatorKey()),
            childSplit.leftPageId(),
            childSplit.rightPageId());
      }
    }

    InternalNode candidate = new InternalNode(internalNode.pageId(), rootKeys, rootChildPageIds);
    if (sizeEstimator.fits(candidate, options.pageSize())) {
      long newPageId = pageAllocator.allocatePage();
      InternalNode newInternal = new InternalNode(newPageId, rootKeys, rootChildPageIds);
      nodePages.write(newPageId, newInternal);
      log.debug(
          "Copied internal page {} to page {} after editing child index {}",
          internalNode.pageId(),
          newPageId,
          childIndex);
      return new Replaced(newPageId, retiredPageIds);
    }

    log.info(
        "Internal page {} does not fit after child update; splitting",
        internalNode.pageId());
    return new Split(internalNodeSplitter.split(rootKeys, rootChildPageIds), retiredPageIds);
  }

  private static LeafEdit editLeaf(LeafNode leafNode, byte[] keyCopy, byte[] valueCopy) {
    List<byte[]> keys = new ArrayList<>(leafNode.keys());
    List<byte[]> values = new ArrayList<>(leafNode.values());
    int existingIndex = BTreeSearch.findKeyIndex(keys, keyCopy);
    if (existingIndex >= 0) {
      values.set(existingIndex, valueCopy);
      return new LeafEdit(keys, values, existingIndex, true);
    } else {
      int insertIndex = BTreeSearch.insertionIndex(keys, keyCopy);
      keys.add(insertIndex, keyCopy);
      values.add(insertIndex, valueCopy);
      return new LeafEdit(keys, values, insertIndex, false);
    }
  }

  private record LeafEdit(
      List<byte[]> keys, List<byte[]> values, int changedIndex, boolean replacedExistingKey) {}

  sealed interface InsertResult permits Replaced, Split {
    List<Long> retiredPageIds();
  }

  record Replaced(long pageId, List<Long> retiredPageIds) implements InsertResult {
    Replaced {
      BTreePreconditions.requirePositive(pageId, "pageId");
      retiredPageIds = immutableRetiredPageIds(retiredPageIds);
    }
  }

  record Split(SplitResult result, List<Long> retiredPageIds) implements InsertResult {
    Split {
      BTreePreconditions.requireNonNull(result, "result");
      retiredPageIds = immutableRetiredPageIds(retiredPageIds);
    }
  }

  private static List<Long> immutableRetiredPageIds(List<Long> retiredPageIds) {
    BTreePreconditions.requireNonNull(retiredPageIds, "retiredPageIds");
    List<Long> copied = new ArrayList<>(retiredPageIds.size());
    for (int i = 0; i < retiredPageIds.size(); i++) {
      Long pageId =
          BTreePreconditions.requireNonNull(
              retiredPageIds.get(i), "retiredPageIds[" + i + "]");
      BTreePreconditions.requirePositive(pageId, "retiredPageIds[" + i + "]");
      copied.add(pageId);
    }
    return Collections.unmodifiableList(copied);
  }
}

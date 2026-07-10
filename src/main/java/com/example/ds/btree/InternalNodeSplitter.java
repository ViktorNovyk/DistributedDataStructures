package com.example.ds.btree;

import com.example.ds.btree.node.InternalNode;
import com.example.ds.btree.node.SplitResult;
import com.example.ds.btree.page.PageAllocator;
import com.example.ds.btree.serde.SizeEstimator;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class InternalNodeSplitter {
  private static final Logger log = LoggerFactory.getLogger(InternalNodeSplitter.class);

  private final BTreeOptions options;
  private final PageAllocator pageAllocator;
  private final NodePageRepository nodePages;
  private final SizeEstimator sizeEstimator;

  InternalNodeSplitter(
      BTreeOptions options,
      PageAllocator pageAllocator,
      NodePageRepository nodePages,
      SizeEstimator sizeEstimator) {
    this.options = BTreePreconditions.requireNonNull(options, "options");
    this.pageAllocator = BTreePreconditions.requireNonNull(pageAllocator, "pageAllocator");
    this.nodePages = BTreePreconditions.requireNonNull(nodePages, "nodePages");
    this.sizeEstimator = BTreePreconditions.requireNonNull(sizeEstimator, "sizeEstimator");
  }

  SplitResult split(List<byte[]> keys, List<Long> childPageIds) {
    if (keys.size() < 3) {
      throw new BTreeException("Internal node cannot be split with fewer than three keys");
    }

    SplitCandidate bestCandidate = null;
    for (int promoteIndex = 1; promoteIndex < keys.size() - 1; promoteIndex++) {
      List<byte[]> leftKeys = new ArrayList<>(keys.subList(0, promoteIndex));
      List<Long> leftChildren = new ArrayList<>(childPageIds.subList(0, promoteIndex + 1));
      byte[] separator = keys.get(promoteIndex);
      List<byte[]> rightKeys = new ArrayList<>(keys.subList(promoteIndex + 1, keys.size()));
      List<Long> rightChildren =
          new ArrayList<>(childPageIds.subList(promoteIndex + 1, childPageIds.size()));

      InternalNode leftCandidate = new InternalNode(1, leftKeys, leftChildren);
      InternalNode rightCandidate = new InternalNode(1, rightKeys, rightChildren);
      int leftSize = sizeEstimator.internalSize(leftCandidate);
      int rightSize = sizeEstimator.internalSize(rightCandidate);
      if (leftSize > options.pageSize() || rightSize > options.pageSize()) {
        continue;
      }

      SplitCandidate candidate =
          new SplitCandidate(
              leftKeys,
              leftChildren,
              separator,
              rightKeys,
              rightChildren,
              Math.abs(leftSize - rightSize));
      if (bestCandidate == null || candidate.imbalanceBytes() < bestCandidate.imbalanceBytes()) {
        bestCandidate = candidate;
      }
    }

    if (bestCandidate == null) {
      throw new BTreeException("Updated internal node cannot be split into two pages");
    }

    long leftPageId = pageAllocator.allocatePage();
    long rightPageId = pageAllocator.allocatePage();
    InternalNode left =
        new InternalNode(leftPageId, bestCandidate.leftKeys(), bestCandidate.leftChildren());
    InternalNode right =
        new InternalNode(rightPageId, bestCandidate.rightKeys(), bestCandidate.rightChildren());
    nodePages.write(leftPageId, left);
    nodePages.write(rightPageId, right);
    log.info(
        "Split internal node into left page {} with {} keys and right page {} with {} keys; promoted separator {}",
        leftPageId,
        bestCandidate.leftKeys().size(),
        rightPageId,
        bestCandidate.rightKeys().size(),
        BTreeLog.key(bestCandidate.separator()));
    return new SplitResult(bestCandidate.separator(), leftPageId, rightPageId);
  }

  private record SplitCandidate(
      List<byte[]> leftKeys,
      List<Long> leftChildren,
      byte[] separator,
      List<byte[]> rightKeys,
      List<Long> rightChildren,
      int imbalanceBytes) {}
}

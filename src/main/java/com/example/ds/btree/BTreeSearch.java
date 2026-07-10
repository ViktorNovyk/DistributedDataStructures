package com.example.ds.btree;

import com.example.ds.btree.node.InternalNode;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class BTreeSearch {
  private static final Logger log = LoggerFactory.getLogger(BTreeSearch.class);

  private BTreeSearch() {}

  static long childPageId(InternalNode node, byte[] key) {
    int childIndex = findChildIndex(node.keys(), key);
    long childPageId = node.childPageIds().get(childIndex);
    log.debug(
        "Visited internal page {}, selected child index {} page {} for key {}",
        node.pageId(),
        childIndex,
        childPageId,
        BTreeLog.key(key));
    return childPageId;
  }

  static int findChildIndex(List<byte[]> separatorKeys, byte[] key) {
    int low = 0;
    int high = separatorKeys.size();

    while (low < high) {
      int mid = low + (high - low) / 2;
      int comparison = ByteArrayComparator.INSTANCE.compare(key, separatorKeys.get(mid));
      if (comparison < 0) {
        high = mid;
      } else {
        low = mid + 1;
      }
    }

    return low;
  }

  static int findKeyIndex(List<byte[]> keys, byte[] key) {
    int low = 0;
    int high = keys.size() - 1;

    while (low <= high) {
      int mid = low + (high - low) / 2;
      int comparison = ByteArrayComparator.INSTANCE.compare(keys.get(mid), key);
      if (comparison < 0) {
        low = mid + 1;
      } else if (comparison > 0) {
        high = mid - 1;
      } else {
        return mid;
      }
    }

    return -1;
  }

  static int insertionIndex(List<byte[]> keys, byte[] key) {
    int low = 0;
    int high = keys.size();

    while (low < high) {
      int mid = low + (high - low) / 2;
      int comparison = ByteArrayComparator.INSTANCE.compare(keys.get(mid), key);
      if (comparison < 0) {
        low = mid + 1;
      } else {
        high = mid;
      }
    }

    return low;
  }
}

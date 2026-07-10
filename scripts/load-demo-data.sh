#!/usr/bin/env bash
set -euo pipefail

BASE_URL="${BTREE_URL:-http://localhost:8080}"
MODE="standard"
SHUFFLE=false
SHUFFLE_SEED="${BTREE_SHUFFLE_SEED:-20260710}"

usage() {
  echo "Usage: $0 [--large|--multi-internal] [--shuffle] [--seed VALUE]" >&2
  echo "  no argument       Load a compact demo dataset" >&2
  echo "  --large           Load a denser demo dataset" >&2
  echo "  --multi-internal  Load enough records to show multiple internal nodes" >&2
  echo "  --shuffle         Deterministically shuffle --multi-internal records" >&2
  echo "  --seed VALUE      Shuffle seed, default: $SHUFFLE_SEED" >&2
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --large | --multi-internal)
      MODE="$1"
      shift
      ;;
    --shuffle)
      SHUFFLE=true
      shift
      ;;
    --seed)
      if [[ $# -lt 2 ]]; then
        usage
        exit 2
      fi
      SHUFFLE_SEED="$2"
      shift 2
      ;;
    *)
      usage
      exit 2
      ;;
  esac
done

if [[ "$SHUFFLE" == true && "$MODE" != "--multi-internal" ]]; then
  usage
  echo "Error: --shuffle is supported only with --multi-internal" >&2
  exit 2
fi

KEYS=()
VALUES=()

send_put() {
  local key="$1"
  local value="$2"

  curl -fsS \
    -X POST "$BASE_URL/api/btree/put" \
    -H 'Content-Type: application/json' \
    --data "{\"key\":\"$key\",\"value\":\"$value\"}" \
    >/dev/null

  printf 'put %-18s -> %s\n' "$key" "$value"
}

put() {
  local key="$1"
  local value="$2"

  if [[ "$SHUFFLE" == true ]]; then
    KEYS+=("$key")
    VALUES+=("$value")
    return
  fi

  send_put "$key" "$value"
}

flush_shuffled_puts() {
  local order_file
  order_file="$(mktemp)"

  for i in "${!KEYS[@]}"; do
    local rank
    rank="$(printf '%s\t%s' "$SHUFFLE_SEED" "${KEYS[$i]}" | cksum | awk '{print $1}')"
    printf '%s\t%s\n' "$rank" "$i" >>"$order_file"
  done

  while IFS=$'\t' read -r _ index; do
    send_put "${KEYS[$index]}" "${VALUES[$index]}"
  done < <(sort -n -k1,1 -k2,2n "$order_file")

  rm -f "$order_file"
}

if [[ "$SHUFFLE" == true ]]; then
  echo "Loading $MODE demo data into $BASE_URL in deterministic shuffle order (seed: $SHUFFLE_SEED)"
else
  echo "Loading $MODE demo data into $BASE_URL"
fi

put "book:clean-code" "Clean Code by Robert Martin, shelf A1"
put "book:database" "Database Internals by Alex Petrov, shelf A2"
put "book:designing-data" "Designing Data-Intensive Applications by Martin Kleppmann"
put "book:distributed" "Distributed Systems by Maarten van Steen, shelf A4"
put "book:java" "Effective Java by Joshua Bloch, shelf A5"
put "book:networking" "Computer Networking, top-down approach"
put "book:operating-systems" "Operating Systems Three Easy Pieces"
put "book:refactoring" "Refactoring by Martin Fowler"
put "book:storage" "Data storage engines and B-tree indexes"
put "book:transactions" "Transaction processing concepts"

put "city:amsterdam" "Netherlands, canals and bicycles"
put "city:barcelona" "Spain, Sagrada Familia and beaches"
put "city:berlin" "Germany, museums and startup offices"
put "city:copenhagen" "Denmark, harbor and cycling lanes"
put "city:dublin" "Ireland, software teams and pubs"
put "city:edinburgh" "Scotland, castle and old town"
put "city:florence" "Italy, renaissance art and bridges"
put "city:helsinki" "Finland, design district and islands"
put "city:kyiv" "Ukraine, hills near the Dnipro river"
put "city:lisbon" "Portugal, trams and viewpoints"
put "city:madrid" "Spain, parks and late dinners"
put "city:oslo" "Norway, fjord and modern architecture"
put "city:prague" "Czechia, old square and bridges"
put "city:stockholm" "Sweden, islands and metro art"
put "city:vienna" "Austria, coffee houses and music"
put "city:warsaw" "Poland, rebuilt old town and business district"

put "customer:ada" "Ada Lovelace, plan analytical reports"
put "customer:alan" "Alan Turing, interested in secure messaging"
put "customer:barbara" "Barbara Liskov, account tier enterprise"
put "customer:donald" "Donald Knuth, prefers printed invoices"
put "customer:edsger" "Edsger Dijkstra, requested shortest-path demo"
put "customer:grace" "Grace Hopper, account tier education"
put "customer:katherine" "Katherine Johnson, analytics workspace"
put "customer:leslie" "Leslie Lamport, distributed logs project"
put "customer:margaret" "Margaret Hamilton, reliability review"
put "customer:niklaus" "Niklaus Wirth, compact systems project"

if [[ "$MODE" != "--large" && "$MODE" != "--multi-internal" ]]; then
  echo
  echo "Done. Refresh $BASE_URL to see the updated tree."
  echo "Run '$0 --large' for a denser dataset."
  echo "Run '$0 --multi-internal' to showcase multiple internal nodes."
  echo "Run '$0 --multi-internal --shuffle' for deterministic shuffled inserts."
  echo "Snapshot endpoint: $BASE_URL/api/btree/snapshot"
  exit 0
fi

put "order:1001" "3 notebooks, paid, delivery Kyiv"
put "order:1002" "1 keyboard, paid, delivery Lviv"
put "order:1003" "2 monitors, awaiting payment"
put "order:1004" "5 USB-C cables, paid, pickup"
put "order:1005" "1 ergonomic chair, shipped"
put "order:1006" "4 desk lamps, packed"
put "order:1007" "2 webcams, paid, delivery Warsaw"
put "order:1008" "1 microphone, returned"
put "order:1009" "6 whiteboards, invoice requested"
put "order:1010" "1 router, paid, delivery Berlin"
put "order:1011" "8 SSD drives, warehouse reserved"
put "order:1012" "2 laptops, security review"

put "product:backpack" "Travel backpack, 30L, color graphite"
put "product:coffee" "Medium roast coffee beans, 1kg"
put "product:desk" "Standing desk, oak top, black frame"
put "product:headphones" "Noise cancelling headphones"
put "product:lamp" "LED desk lamp with warm light"
put "product:mouse" "Wireless mouse, silent buttons"
put "product:notebook" "Dotted notebook, 120 pages"
put "product:pen" "Gel pen, blue ink, pack of ten"
put "product:plant" "Small office plant in ceramic pot"
put "product:router" "Wi-Fi router for office network"
put "product:thermos" "Steel thermos, 500ml"
put "product:webcam" "1080p webcam with privacy cover"

put "team:backend" "Owns B-tree store, codecs, mmap persistence"
put "team:frontend" "Owns debug UI, graph layout, page details"
put "team:qa" "Owns concurrency tests and persistence checks"
put "team:research" "Owns benchmarks and page layout experiments"
put "team:support" "Owns demo scripts and troubleshooting notes"

put "ticket:btree-101" "Add persistent header page"
put "ticket:btree-102" "Implement leaf node split"
put "ticket:btree-103" "Implement internal node split"
put "ticket:btree-104" "Add copy-on-write page publication"
put "ticket:btree-105" "Add free-list backed page reuse"
put "ticket:btree-106" "Add web UI file visualizer"
put "ticket:btree-107" "Show occupied bytes in node details"

if [[ "$MODE" == "--multi-internal" ]]; then
  for number in $(seq -w 1 60); do
    put "article:$number" "Knowledge base article $number about operating a distributed storage system"
  done

  for number in $(seq -w 1 60); do
    put "device:$number" "Lab device $number, rack row $((10#$number % 12 + 1)), health check passed"
  done

  for number in $(seq -w 1 60); do
    put "invoice:$number" "Invoice $number for demo customer account, status approved"
  done

  for number in $(seq -w 1 60); do
    put "metric:$number" "Metric sample $number, p50 latency stable, p99 latency under review"
  done

  for number in $(seq -w 1 60); do
    put "session:$number" "Demo session $number, reader snapshot and writer update scenario"
  done
fi

if [[ "$SHUFFLE" == true ]]; then
  flush_shuffled_puts
fi

echo
echo "Done. Refresh $BASE_URL to see the updated tree."
if [[ "$MODE" == "--large" ]]; then
  echo "Run '$0 --multi-internal' to showcase multiple internal nodes."
elif [[ "$SHUFFLE" == true ]]; then
  echo "Shuffle seed: $SHUFFLE_SEED"
else
  echo "Run '$0 --multi-internal --shuffle' for deterministic shuffled inserts."
fi
echo "Snapshot endpoint: $BASE_URL/api/btree/snapshot"

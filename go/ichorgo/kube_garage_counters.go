package ichorgo

import (
	"context"
	"slices"
	"strconv"
	"strings"
)

// garageUnread is a counter no source gave: it is shown as unknown, never as 0.
const garageUnread int64 = -1

// garageCounters are one node's queues, each garageUnread when it could not be read.
type garageCounters struct {
	resyncQueue, resyncErrors, tables int64
	// tablesPartial: the release does not report every table queue (no InsQueue before v2).
	tablesPartial bool
}

func unreadGarageCounters() garageCounters {
	return garageCounters{resyncQueue: garageUnread, resyncErrors: garageUnread, tables: garageUnread}
}

// counters reads a node's queues whatever its Garage version: the structured fields
// (v2.3 on), else the text the older v2 releases answer with. A field that is absent, or
// that a later release renames, leaves its counter unread.
func (s garageNodeStats) counters() garageCounters {
	out := unreadGarageCounters()

	if b := s.BlockManagerStats; b != nil {
		out.resyncQueue, out.resyncErrors = garageCount(b.ResyncQueueLen), garageCount(b.ResyncErrors)
	}

	for i, t := range s.TableStats {
		sum := garageSum(garageCount(t.InsertQueueLen), garageCount(t.MerkleQueueLen), garageCount(t.GcQueueLen))
		if i > 0 {
			sum = garageSum(out.tables, sum)
		}

		out.tables = sum
		if sum == garageUnread {
			break
		}
	}

	text := parseGarageFreeform(s.Freeform)

	out.resyncQueue = garageFirstRead(out.resyncQueue, text.resyncQueue)
	out.resyncErrors = garageFirstRead(out.resyncErrors, text.resyncErrors)

	if out.tables == garageUnread {
		out.tables, out.tablesPartial = text.tables, text.tablesPartial
	}

	return out
}

func garageCount(v *int64) int64 {
	if v == nil || *v < 0 {
		return garageUnread
	}

	return *v
}

func garageFirstRead(values ...int64) int64 {
	for _, v := range values {
		if v >= 0 {
			return v
		}
	}

	return garageUnread
}

// garageSum adds counters that only mean something together: one unread, all unread.
func garageSum(values ...int64) int64 {
	var sum int64

	for _, v := range values {
		if v < 0 {
			return garageUnread
		}

		sum += v
	}

	return sum
}

// garageQueueColumns are the queues in the table of `garage stats`.
var garageQueueColumns = []string{"MklTodo", "InsQueue", "GcTodo"}

// parseGarageFreeform reads the queues out of the `garage stats` text. Table columns are
// found by their header, not by position.
func parseGarageFreeform(text string) garageCounters {
	out := unreadGarageCounters()

	var (
		columns []int // of the queues in the table being read, nil outside it
		width   int
	)

	for line := range strings.SplitSeq(text, "\n") {
		line = strings.TrimSpace(line)
		fields := strings.Fields(line)

		if label, value, ok := strings.Cut(line, ":"); ok {
			columns = nil

			switch strings.ToLower(label) {
			case "resync queue length":
				out.resyncQueue = garageLeadingCount(value)
			case "blocks with resync errors":
				out.resyncErrors = garageLeadingCount(value)
			}

			continue
		}

		if len(fields) == 0 {
			columns = nil

			continue
		}

		if columns == nil {
			for _, name := range garageQueueColumns {
				if c := slices.Index(fields, name); c >= 0 {
					columns = append(columns, c)
				}
			}

			if columns != nil {
				width, out.tablesPartial = len(fields), len(columns) < len(garageQueueColumns)
			}

			continue
		}

		if len(fields) != width {
			out.tables = garageUnread

			break
		}

		row := make([]int64, 0, len(columns)+1)
		for _, c := range columns {
			row = append(row, garageLeadingCount(fields[c]))
		}

		// The first row starts the sum; an unread one ends it.
		if out.tables >= 0 {
			row = append(row, out.tables)
		}

		if out.tables = garageSum(row...); out.tables == garageUnread {
			columns = nil
		}
	}

	return out
}

// garageLeadingCount is the number a value starts with, as in "291 (~= number of blocks)".
func garageLeadingCount(value string) int64 {
	fields := strings.Fields(value)
	if len(fields) == 0 {
		return garageUnread
	}

	n, err := strconv.ParseInt(fields[0], 10, 64)
	if err != nil || n < 0 {
		return garageUnread
	}

	return n
}

// readGarageStatsText fills the totals from `garage stats -a`, for the releases without
// json-api (before v2): the same text, one section per node of the layout. A node that did
// not answer has a section without counters.
func readGarageStatsText(ctx context.Context, run execFunc, t garageTarget, inst *garageInstance) {
	out, err := garageRun(ctx, run, t, garageCommands.statsText)
	if err != nil {
		return
	}

	var totals garageTotals

	for section := range strings.SplitSeq(string(out), "======================") {
		if strings.HasPrefix(strings.TrimSpace(section), "Stats for node ") {
			totals.add(parseGarageFreeform(section))
		}
	}

	totals.apply(inst)
}

// applyGarageStats fills the nodes' queues and their totals. A node that is up but whose
// counter is unread makes the total a lower bound (the Partial flags), or unknown when the
// rest adds up to 0: "none seen" is not "none".
func applyGarageStats(inst *garageInstance, stats garageMulti[garageNodeStats]) {
	var totals garageTotals

	seen := map[string]bool{}

	for i := range inst.Nodes {
		n := &inst.Nodes[i]
		seen[n.ID] = true
		n.StatsError = stats.Error[n.ID]

		c := unreadGarageCounters()
		if s, ok := stats.Success[n.ID]; ok {
			c = s.counters()
		} else if !n.Up {
			// A node that is away has no queue at work; its last gossiped one is stale.
			n.ResyncQueue = garageUnread

			continue
		}

		// n.ResyncQueue holds what GetClusterStatus said, on the releases that tell.
		n.ResyncQueue = garageFirstRead(c.resyncQueue, n.ResyncQueue)
		n.ResyncErrors, n.TableSyncQueue = c.resyncErrors, c.tables

		c.resyncQueue = n.ResyncQueue
		totals.add(c)
	}

	// Nodes the status did not list (or no status at all).
	for id, s := range stats.Success {
		if !seen[id] {
			totals.add(s.counters())
		}
	}

	for id := range stats.Error {
		if !seen[id] {
			totals.add(unreadGarageCounters())
		}
	}

	totals.apply(inst)
}

// garageTotals are a cluster's queues, added node by node.
type garageTotals struct{ queue, failing, tables garageTotal }

func (t *garageTotals) add(c garageCounters) {
	t.queue.add(c.resyncQueue)
	t.failing.add(c.resyncErrors)
	t.tables.add(c.tables)

	if c.tablesPartial {
		t.tables.unread++
	}
}

func (t *garageTotals) apply(inst *garageInstance) {
	inst.ResyncQueue, inst.ResyncErrors, inst.TableSyncQueue = t.queue.value(), t.failing.value(), t.tables.value()
	inst.ResyncQueuePartial, inst.ResyncErrorsPartial, inst.TableSyncQueuePartial = t.queue.partial(), t.failing.partial(), t.tables.partial()
}

// garageTotal adds one counter over the nodes, keeping count of what was not told.
type garageTotal struct {
	sum          int64
	read, unread int
}

func (t *garageTotal) add(v int64) {
	if v < 0 {
		t.unread++

		return
	}

	t.read++
	t.sum += v
}

func (t *garageTotal) value() int64 {
	if t.read == 0 || (t.unread > 0 && t.sum == 0) {
		return garageUnread
	}

	return t.sum
}

func (t *garageTotal) partial() bool { return t.unread > 0 && t.value() >= 0 }

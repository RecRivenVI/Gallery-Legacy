package reading

import (
	"encoding/json"
	"fmt"
	"sort"
	"strconv"

	"github.com/RecRivenVI/Gallery-Legacy/internal/catalog"
	"github.com/RecRivenVI/Gallery-Legacy/internal/protocol"
)

// Keep one window of compact ranks per reader, never tag text or a live
// transaction. Query.Key binds the scope, generation, revision and sort.
const maxCachedTags = 128 * 1024

type tagRank struct{ id, works int64 }
type tagRanking struct {
	key          string
	start, total int64
	ranks        []tagRank
}

func (r *tagRanking) lookup(q protocol.Query, offset int64, after func(tagRank) bool) ([]tagRank, bool, bool) {
	if r == nil || r.key != q.Key {
		return nil, false, false
	}
	if q.Cursor != nil {
		i := sort.Search(len(r.ranks), func(i int) bool { return after(r.ranks[i]) })
		if i == 0 && r.start != 0 {
			return nil, false, false // Cursor may precede this window.
		}
		offset = r.start + int64(i)
	}
	end := min(r.total, offset+q.Limit)
	if offset < r.start || end > r.start+int64(len(r.ranks)) {
		return nil, false, false
	}
	return r.ranks[min(offset, end)-r.start : end-r.start], end < r.total, true
}

func (v *View) rankedTags(q protocol.Query, offset int64) (searchResult, error) {
	var result searchResult
	var last tagRank
	if q.Cursor != nil {
		// Both fields have already been validated by ParseQuery.
		last.id, _ = strconv.ParseInt(q.Cursor["tagId"], 10, 64)
		last.works, _ = strconv.ParseInt(q.Cursor["value"], 10, 64)
	}
	after := func(r tagRank) bool {
		return q.Cursor == nil || r.works < last.works || (r.works == last.works && r.id < last.id)
	}
	// A live view without a revision cannot safely reuse a previous snapshot.
	cacheable := (!v.live || q.Revision != nil) && q.Text == ""
	var index *tagRanking
	if cacheable {
		index = v.tagRanks.Load()
	}
	page, more, hit := index.lookup(q, offset, after)
	if hit {
		result.total = index.total
	} else {
		query, args := v.tagRankQuery(q)
		rows, err := v.tx.QueryContext(v.ctx, query, args...)
		if err != nil {
			return result, fmt.Errorf("rank tags: %w", err)
		}
		defer rows.Close()
		// Center a new window around deep page requests. Even directories
		// larger than the cache can scroll in both directions without regrouping.
		index = &tagRanking{key: q.Key, start: max(0, offset-maxCachedTags/2)}
		for rows.Next() {
			var r tagRank
			if err := rows.Scan(&r.id, &r.works); err != nil {
				return result, fmt.Errorf("read tag rank: %w", err)
			}
			if !after(r) {
				index.start = result.total + 1
			} else if result.total >= offset {
				if int64(len(page)) < q.Limit {
					page = append(page, r)
				} else {
					more = true
				}
			}
			if cacheable && result.total >= index.start && len(index.ranks) < maxCachedTags {
				index.ranks = append(index.ranks, r)
			}
			result.total++
		}
		if err := rows.Err(); err != nil {
			return result, fmt.Errorf("iterate tag ranks: %w", err)
		}
		if cacheable && len(index.ranks) > 0 {
			index.total = result.total
			v.tagRanks.Store(index)
		}
	}
	if len(page) == 0 {
		return result, nil
	}
	// Only resolve the labels on this page, in the same read snapshot.
	ids := make([]int64, len(page))
	for i, r := range page {
		ids[i] = r.id
	}
	raw, _ := json.Marshal(ids)
	rows, err := v.rows("SELECT t.tag_id, t.display_value FROM json_each(?) AS j JOIN "+v.table("tags")+" AS t ON t.tag_id=j.value ORDER BY j.key", string(raw))
	if err != nil {
		return result, err
	}
	if len(rows) != len(page) {
		return result, fmt.Errorf("tag ranking and catalog disagree")
	}
	for i, row := range rows {
		row["work_count"] = page[i].works
	}
	result.rows = rows
	if more {
		tail := page[len(page)-1]
		result.cursor = map[string]string{"tagId": id(tail.id), "value": strconv.FormatInt(tail.works, 10)}
	}
	return result, nil
}

func (v *View) tagRankQuery(q protocol.Query) (string, []any) {
	scope := q.Platforms
	if len(scope) == 0 && q.PlatformID != nil {
		scope = []string{*q.PlatformID}
	}
	text := catalog.NormalizeQuery(q.Text)
	var args []any
	var filter string
	if len(scope) == 0 {
		if text != "" {
			filter = " AND instr(normalized_key,?)>0"
			args = append(args, text)
		}
		return "SELECT tag_id,work_count FROM " + v.table("tags") + " WHERE work_count>0" + filter + " ORDER BY work_count DESC,tag_id DESC", args
	}
	// The global tag counter cannot rank a subset of platforms. Start with
	// the selected works, using the unique (work_id,tag_id) projection.
	raw, _ := json.Marshal(scope)
	args = append(args, string(raw))
	if text != "" {
		filter = " AND wt.tag_id IN (SELECT tag_id FROM " + v.table("tags") + " WHERE instr(normalized_key,?)>0)"
		args = append(args, text)
	}
	return "SELECT wt.tag_id,count(*) AS n FROM " + v.table("work_sort") + " s CROSS JOIN " + v.table("work_tags") + " wt ON wt.work_id=s.work_id WHERE s.platform_id IN (SELECT value FROM json_each(?))" + filter + " GROUP BY wt.tag_id ORDER BY n DESC,wt.tag_id DESC", args
}

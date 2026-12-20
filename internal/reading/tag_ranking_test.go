package reading_test

import (
	"context"
	"database/sql"
	"net/url"
	"testing"

	"github.com/RecRivenVI/Gallery-Legacy/internal/reading"
)

func TestRankedTagDirectory(t *testing.T) {
	// Only the search projections are needed. The same tag has different
	// counts on the two platforms; the last tag no longer has any works.
	db, err := sql.Open("sqlite", ":memory:")
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	db.SetMaxOpenConns(1)
	_, err = db.Exec(`
CREATE TABLE live_work_sort(work_id INTEGER PRIMARY KEY,platform_id TEXT);
CREATE TABLE live_work_tags(work_id INTEGER,tag_id INTEGER,PRIMARY KEY(work_id,tag_id)) WITHOUT ROWID;
CREATE TABLE live_tags(tag_id INTEGER PRIMARY KEY, display_value TEXT,normalized_key TEXT,work_count INTEGER);
INSERT INTO live_work_sort VALUES(1,'pixiv'),(2,'pixiv'),(3,'X'),(4,'X');
INSERT INTO live_tags VALUES(1,'Sea','sea',2),(2,'Moon','moon',1),(3,'Wind','wind',3),(4,'sky,blue','sky,blue',1),(5,'old','old',0);
INSERT INTO live_work_tags VALUES(1,1),(2,1),(2,2),(2,3),(3,3),(4,3),(4,4);`)
	if err != nil {
		t.Fatal(err)
	}
	r := &reading.Reader{DB: db, Live: true, Epoch: "test"}
	revision := int64(1)
	get := func(query string, failure string) reading.Row {
		t.Helper()
		params, err := url.ParseQuery(query)
		if err != nil {
			t.Fatal(err)
		}
		v, err := r.Snapshot(context.Background(), func(view *reading.View) (any, error) { return view.Page("tags", params, &revision) })
		if failure != "" {
			if err == nil || err.Error() != failure {
				t.Fatalf("%s: expected %s, got %v", query, failure, err)
			}
			return nil
		}
		if err != nil {
			t.Fatal(err)
		}
		return v.(reading.Row)
	}
	check := func(query string, total int64, ids ...string) reading.Row {
		t.Helper()
		res := get(query, "")
		items := res["items"].([]reading.Row)
		if res["total"] != total || len(items) != len(ids) {
			t.Fatalf("wrong page for %s: %v", query, res)
		}
		for i, id := range ids {
			if items[i]["id"] != id {
				t.Fatalf("wrong order for %s: %v", query, items)
			}
		}
		return res
	}
	const sort = "sort=posts_desc"
	const scoped = sort + "&platforms=pixiv&pageSize=2"
	first := check(scoped, 3, "1", "3")
	if first["items"].([]reading.Row)[1]["workCount"] != int64(1) {
		t.Fatal("platform count leaked")
	}
	cursor := *first["cursor"].(*string)
	check(scoped+"&page=2", 3, "2")
	next := check(scoped+"&cursor="+cursor, 3, "2")
	if next["cursor"].(*string) != nil {
		t.Fatal("cursor beyond last tag")
	}
	check(scoped+"&page=3", 3)
	check(sort+"&platforms=X,pixiv", 4, "3", "1", "4", "2")
	check(sort, 4, "3", "1", "4", "2")
	check(sort+"&platform=X", 2, "3", "4")
	check(sort+"&platform=pixiv&q=MOON", 1, "2")
	check(sort+"&platform=Fantia", 0)
	check("platform=pixiv", 3, "1", "2", "3")
	check(scoped+"&cursor="+cursor, 3, "2") // uncached tie continuation
	get(sort+"&platforms=X&pageSize=2&cursor="+cursor, "CURSOR_CONTEXT_MISMATCH")
	get("sort=name_asc", "INVALID_PARAMETER")
	_, err = db.Exec("DELETE FROM live_work_tags WHERE work_id=2 AND tag_id=1; UPDATE live_tags SET work_count=1 WHERE tag_id=1")
	if err != nil {
		t.Fatal(err)
	}
	revision++
	get(scoped+"&cursor="+cursor, "CONTENT_CHANGED")
	get(scoped+"&rev=1", "CONTENT_CHANGED")
	check(scoped, 3, "3", "2")
}

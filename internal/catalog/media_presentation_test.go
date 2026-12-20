package catalog

import (
	"context"
	"reflect"
	"testing"

	"github.com/RecRivenVI/Gallery-Legacy/api"
	"github.com/RecRivenVI/Gallery-Legacy/internal/metadata"
)

func TestMediaFindingsAndInventoryReplacement(t *testing.T) {
	w := testWriter(t)
	ctx := context.Background()
	files := []File{
		{Relative: "1.png", Key: "1.png", Name: "1.png", Extension: ".png", Kind: "image", Size: 10, Mtime: 100},
		{Relative: "2.webm", Key: "2.webm", Name: "2.webm", Extension: ".webm", Kind: "video", Size: 20, Mtime: 200},
	}
	prepare := func(zipStamp int64) PreparedWork {
		p := Fill("pixiv", "700", "2026-11-20_123", `700\2026-11-20_123`, 1, "valid", int64(300), int64(30), metadata.New(), "", "inventory", files)
		p.Qualified = true
		p.Work["source_work_id"] = "123"
		p.Children["live_scan_files"] = []Row{
			{"key": `700\2026-11-20_123\2.zip`, "relative": `700\2026-11-20_123\2.zip`, "size": int64(40), "mtime": zipStamp},
			{"key": `700\2026-11-20_123\metadata.json`, "relative": `700\2026-11-20_123\metadata.json`, "size": int64(30), "mtime": int64(300)},
		}
		return p
	}
	revision, err := w.Batch(ctx, []PreparedWork{prepare(400)})
	if err != nil {
		t.Fatal(err)
	}
	var imageID int64
	if err = w.DB.QueryRow("SELECT media_id FROM media WHERE filesystem_file_name='1.png'").Scan(&imageID); err != nil {
		t.Fatal(err)
	}
	candidates, err := UgoiraCandidates(ctx, w.DB, 0, 16)
	if err != nil || len(candidates) != 1 || candidates[0].Zip != "2.zip" || candidates[0].SourceID != "123" {
		t.Fatal(candidates, err)
	}
	pair := candidates[0]
	findings := []MediaFinding{
		{MediaID: imageID, Size: 10, Mtime: 100, ProbeVersion: api.MediaProbeVersion, Kind: "animation"},
		{MediaID: pair.MediaID, Size: pair.WebMSize, Mtime: pair.WebMMtime, Ugoira: &pair, Frames: `[{"file":"0.jpg","delay":80}]`},
	}
	if err = w.WriteMediaFindings(ctx, findings); err != nil {
		t.Fatal(err)
	}
	flags := func(want []int64) {
		t.Helper()
		got := make([]int64, 3)
		if err := w.DB.QueryRow("SELECT has_image,has_animation,has_video FROM live_work_sort").Scan(&got[0], &got[1], &got[2]); err != nil || !reflect.DeepEqual(want, got) {
			t.Fatal(got, want, err)
		}
	}
	flags([]int64{0, 1, 0})
	state, err := ReadLiveState(ctx, w.DB)
	if err != nil || state.Revision != revision+1 || state.PlatformRevisions["pixiv"] != state.Revision {
		t.Fatal(state, err)
	}
	if repeated, err := UgoiraCandidates(ctx, w.DB, 0, 16); err != nil || len(repeated) != 0 {
		t.Fatal(repeated, err)
	}
	files[0].Mtime++
	if _, err = w.Batch(ctx, []PreparedWork{prepare(401)}); err != nil {
		t.Fatal(err)
	}
	flags([]int64{1, 0, 1})
	if err = w.WriteMediaFindings(ctx, findings); err != nil {
		t.Fatal(err)
	}
	flags([]int64{1, 0, 1})
	candidates, err = UgoiraCandidates(ctx, w.DB, 0, 16)
	if err != nil || len(candidates) != 1 || candidates[0].MediaID != pair.MediaID || candidates[0].ZipMtime != 401 {
		t.Fatal(candidates, err)
	}
}

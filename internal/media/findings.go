package media

import (
	"context"
	"database/sql"
	"encoding/json"
	"fmt"
	"log/slog"
	"path/filepath"
	"strconv"
	"strings"
	"time"

	"github.com/RecRivenVI/Gallery-Legacy/api"
	"github.com/RecRivenVI/Gallery-Legacy/internal/catalog"
	"github.com/RecRivenVI/Gallery-Legacy/internal/instance"
	"github.com/RecRivenVI/Gallery-Legacy/internal/library"
	"github.com/RecRivenVI/Gallery-Legacy/internal/ugoira"
)

func (c *Cache) queueCachedProbe(f File, key string, entry thumbnailEntry) {
	if c.findings == nil || f.probeVersion == api.MediaProbeVersion || f.MediaID == "" || len(c.queue) >= 256 {
		return
	}
	format := strings.ToLower(filepath.Ext(f.Path))
	if entry.DurationMs <= 0 && format != ".gif" && format != ".png" && format != ".webp" {
		return
	}
	key += ":probe"
	if c.pending[key] != nil {
		return
	}
	disk, _ := library.Disk(f.Root)
	j := &job{file: f, key: key, disk: disk, priority: Nearby, probeOnly: true, cachedEntry: thumbnailEntry{Animated: entry.Animated, DurationMs: entry.DurationMs}, done: make(chan struct{})}
	c.pending[key] = j
	c.queue = append(c.queue, j)
	c.ready.Broadcast()
}

func (c *Cache) readCachedFinding(j *job) {
	kind := probeImage(j.file)
	if strings.EqualFold(filepath.Ext(j.file.Path), ".gif") {
		kind = "image"
		if j.cachedEntry.Animated {
			kind = "animation"
		}
	}
	c.offerFinding(j.file, kind, j.cachedEntry.DurationMs)
}

func (c *Cache) offerFinding(f File, kind string, duration int64) {
	if c.findings == nil || f.probeVersion == api.MediaProbeVersion || (kind == "" && duration <= 0) {
		return
	}
	id, err := strconv.ParseInt(f.MediaID, 10, 64)
	if err != nil || id <= 0 {
		return
	}
	select {
	case c.findings <- catalog.MediaFinding{MediaID: id, Size: f.Info.Size(), Mtime: f.Info.ModTime().UnixNano(), ProbeVersion: api.MediaProbeVersion, Kind: kind, DurationMS: duration}:
	default: // A later preview can re-offer an uncommitted finding.
	}
}

func (c *Cache) RunFindings(ctx context.Context, config instance.Config) {
	if c.findings == nil {
		return
	}
	file := filepath.Join(config.InstanceRoot, "live", "catalog.sqlite")
	db, err := sql.Open("sqlite", thumbnailURI(file, "mode=ro&_pragma=busy_timeout(1500)"))
	if err != nil {
		slog.ErrorContext(ctx, "媒体属性回填未能启动", "error", err)
		return
	}
	defer db.Close()
	tick := time.NewTicker(300 * time.Millisecond)
	defer tick.Stop()
	batch := make([]catalog.MediaFinding, 0, 64)
	var after int64
	var sequence uint64
	pairsPending := true
	for {
		select {
		case <-ctx.Done():
			return
		case <-tick.C:
		}
		c.mu.Lock()
		blocked := c.scanning || c.refreshing
		if c.scanSequence != sequence {
			sequence, after, pairsPending = c.scanSequence, 0, true
		}
		c.mu.Unlock()
		if blocked {
			continue
		}
		for len(batch) < cap(batch) && len(c.findings) != 0 {
			batch = append(batch, <-c.findings)
		}
		if pairsPending && len(batch) < cap(batch) {
			candidates, err := catalog.UgoiraCandidates(ctx, db, after, min(16, cap(batch)-len(batch)))
			if err != nil {
				if ctx.Err() == nil {
					slog.WarnContext(ctx, "Ugoira 回填读取失败", "error", err)
				}
				continue
			}
			pairsPending = len(candidates) != 0
			for _, candidate := range candidates {
				if ctx.Err() != nil {
					return
				}
				if !c.beginFinding() {
					break
				}
				f := catalog.MediaFinding{MediaID: candidate.MediaID, Size: candidate.WebMSize, Mtime: candidate.WebMMtime, Ugoira: &candidate}
				f.Frames = validateCandidate(config.Sources["pixiv"], candidate)
				c.finishBackground()
				batch = append(batch, f)
				after = candidate.MediaID
			}
		}
		if len(batch) != 0 && c.beginFinding() {
			if writeFindings(ctx, config, file, batch) {
				batch = batch[:0]
			}
			c.finishBackground()
		}
	}
}

func (c *Cache) beginFinding() bool {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.scanning || c.refreshing || c.ctx.Err() != nil {
		return false
	}
	c.backgroundActive++
	return true
}

func writeFindings(ctx context.Context, config instance.Config, file string, batch []catalog.MediaFinding) bool {
	release, err := library.Lease(filepath.Join(config.StateRoot, "go-scan.lock"))
	if err != nil {
		return false
	}
	defer release()
	writer, err := catalog.Open(file)
	if err == nil {
		defer writer.Close()
		err = writer.WriteMediaFindings(ctx, batch)
	}
	if err != nil && ctx.Err() == nil {
		slog.WarnContext(ctx, "媒体属性未能保存", "error", err)
	}
	return err == nil
}

func validateCandidate(root string, c catalog.UgoiraCandidate) string {
	frames, err := candidateFrames(root, c)
	if err != nil {
		return ""
	}
	data, _ := json.Marshal(frames)
	return string(data)
}

func candidateFrames(root string, c catalog.UgoiraCandidate) ([]ugoira.Frame, error) {
	sidecar, err := library.Join(root, c.Work+"\\metadata.json")
	if err != nil {
		return nil, err
	}
	raw, _, err := library.ReadListedSource(root, sidecar, 4<<20, c.SidecarSize, c.SidecarMtime)
	if err != nil {
		return nil, err
	}
	frames, err := ugoira.ParseSidecar(raw, c.SourceID)
	if err != nil {
		return nil, err
	}
	archive, err := library.Join(root, c.Work+"\\"+c.Zip)
	if err != nil {
		return nil, err
	}
	a, err := ugoira.Open(root, archive, c.ZipSize, c.ZipMtime)
	if err != nil {
		return nil, err
	}
	defer a.Close()
	if err = a.Validate(frames); err != nil {
		return nil, fmt.Errorf("validate Ugoira members: %w", err)
	}
	return frames, nil
}

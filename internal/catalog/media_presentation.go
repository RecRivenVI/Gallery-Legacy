package catalog

import (
	"context"
	"database/sql"
	"fmt"
)

type MediaFinding struct {
	MediaID, Size, Mtime int64
	ProbeVersion         int
	Kind                 string
	DurationMS           int64
	Ugoira               *UgoiraCandidate
	Frames               string
}

type UgoiraCandidate struct {
	MediaID, WorkID, WebMSize, WebMMtime    int64
	Work, Zip, ZipKey, SidecarKey, SourceID string
	ZipSize, ZipMtime                       int64
	SidecarSize, SidecarMtime               int64
}

func UgoiraCandidates(ctx context.Context, db *sql.DB, after int64, limit int) ([]UgoiraCandidate, error) {
	rows, err := db.QueryContext(ctx, `SELECT m.media_id,w.work_id,m.filesystem_size,m.filesystem_mtime_ns,
		w.relative_path,substr(z.relative,length(w.relative_path)+2),z.key,z.size,z.mtime,f.key,f.size,f.mtime,coalesce(w.source_work_id,'')
		FROM media m CROSS JOIN works w ON w.work_id=m.work_id
		JOIN live_scan_files z ON z.work_id=w.work_id AND z.key=w.relative_path_key||char(92)||substr(m.relative_path_key,1,length(m.relative_path_key)-5)||'.zip'
		JOIN live_scan_files f ON f.work_id=w.work_id AND f.key=w.relative_path_key||char(92)||'metadata.json'
		WHERE w.platform_id='pixiv' AND m.media_id>? AND lower(m.filesystem_file_name) LIKE '%.webm'
		AND NOT EXISTS(SELECT 1 FROM live_ugoira u WHERE u.media_id=m.media_id
			AND u.webm_size=m.filesystem_size AND u.webm_mtime=m.filesystem_mtime_ns
			AND u.zip_key=z.key AND u.zip_size=z.size AND u.zip_mtime=z.mtime
			AND u.sidecar_size=f.size AND u.sidecar_mtime=f.mtime)
		ORDER BY m.media_id LIMIT ?`, after, limit)
	if err != nil {
		return nil, fmt.Errorf("select Ugoira candidates: %w", err)
	}
	defer rows.Close()
	var candidates []UgoiraCandidate
	for rows.Next() {
		var c UgoiraCandidate
		if err = rows.Scan(&c.MediaID, &c.WorkID, &c.WebMSize, &c.WebMMtime, &c.Work,
			&c.Zip, &c.ZipKey, &c.ZipSize, &c.ZipMtime, &c.SidecarKey, &c.SidecarSize, &c.SidecarMtime, &c.SourceID); err != nil {
			return nil, err
		}
		candidates = append(candidates, c)
	}
	return candidates, rows.Err()
}

func mediaKinds(t *transaction, work int64) (image, video, animation int, err error) {
	err = t.get(`SELECT coalesce(max(display_kind='image'),0),coalesce(max(display_kind='video'),0),
		coalesce(max(display_kind='animation'),0) FROM live_media_presentation WHERE work_id=?`, work).
		Scan(&image, &video, &animation)
	return
}

func (w *Writer) WriteMediaFindings(ctx context.Context, findings []MediaFinding) error {
	tx, err := w.DB.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	t := transaction{ctx: ctx, tx: tx, owner: w, stmt: map[string]*sql.Stmt{}}
	defer t.close()
	changed := map[int64]string{}
	for _, f := range findings {
		work, platform, visible, err := persistMediaFinding(&t, f)
		if err != nil {
			return fmt.Errorf("persist media finding: %w", err)
		}
		if visible {
			changed[work] = platform
		}
	}
	for work, platform := range changed {
		image, video, animation, err := mediaKinds(&t, work)
		if err != nil {
			return err
		}
		if err = t.exec("UPDATE live_work_sort SET has_image=?,has_video=?,has_animation=? WHERE work_id=?", image, video, animation, work); err != nil {
			return err
		}
		if err = t.exec("UPDATE live_platform_stats SET last_revision=(SELECT revision+1 FROM live_meta WHERE singleton=1) WHERE platform_id=?", platform); err != nil {
			return err
		}
	}
	if len(changed) > 0 {
		if err = t.exec("UPDATE live_meta SET revision=revision+1 WHERE singleton=1"); err != nil {
			return err
		}
	}
	return t.commit()
}

func persistMediaFinding(t *transaction, f MediaFinding) (int64, string, bool, error) {
	var work int64
	var platform, old, now string
	err := t.get(`SELECT m.work_id,w.platform_id,p.display_kind FROM media m
		JOIN works w USING(work_id) JOIN live_media_presentation p USING(media_id)
		WHERE m.media_id=? AND m.filesystem_size=? AND m.filesystem_mtime_ns=?`, f.MediaID, f.Size, f.Mtime).
		Scan(&work, &platform, &old)
	if err == sql.ErrNoRows {
		return 0, "", false, nil
	}
	if err != nil {
		return 0, "", false, err
	}
	if f.Ugoira != nil {
		err = persistUgoira(t, work, f)
	} else {
		err = t.exec(`INSERT INTO live_media_properties VALUES (?,?,?,?,?,?)
			ON CONFLICT(media_id) DO UPDATE SET source_size=excluded.source_size,source_mtime=excluded.source_mtime,
			probe_version=excluded.probe_version,kind=excluded.kind,duration_ms=excluded.duration_ms`,
			f.MediaID, f.Size, f.Mtime, f.ProbeVersion, f.Kind, f.DurationMS)
	}
	if err != nil {
		return 0, "", false, err
	}
	err = t.get("SELECT display_kind FROM live_media_presentation WHERE media_id=?", f.MediaID).Scan(&now)
	return work, platform, old != now, err
}

func persistUgoira(t *transaction, work int64, f MediaFinding) error {
	c := f.Ugoira
	return t.exec(`INSERT INTO live_ugoira SELECT ?,?,?,?,?,?,?,?,?,?
		WHERE EXISTS (SELECT 1 FROM live_scan_files WHERE work_id=? AND key=? AND size=? AND mtime=?)
		AND EXISTS (SELECT 1 FROM live_scan_files WHERE work_id=? AND key=? AND size=? AND mtime=?)
		ON CONFLICT(media_id) DO UPDATE SET webm_size=excluded.webm_size,webm_mtime=excluded.webm_mtime,
		zip_relative=excluded.zip_relative,zip_key=excluded.zip_key,zip_size=excluded.zip_size,zip_mtime=excluded.zip_mtime,
		sidecar_size=excluded.sidecar_size,sidecar_mtime=excluded.sidecar_mtime,frames=excluded.frames`,
		f.MediaID, f.Size, f.Mtime, c.Zip, c.ZipKey, c.ZipSize, c.ZipMtime, c.SidecarSize, c.SidecarMtime, f.Frames,
		work, c.ZipKey, c.ZipSize, c.ZipMtime, work, c.SidecarKey, c.SidecarSize, c.SidecarMtime)
}

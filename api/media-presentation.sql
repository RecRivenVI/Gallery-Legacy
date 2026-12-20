CREATE TABLE live_media_properties (
    media_id INTEGER PRIMARY KEY REFERENCES media(media_id) ON DELETE CASCADE,
    source_size INTEGER NOT NULL,
    source_mtime INTEGER NOT NULL,
    probe_version INTEGER NOT NULL,
    kind TEXT NOT NULL CHECK(kind IN ('','image','animation','video')),
    duration_ms INTEGER NOT NULL
);
CREATE TABLE live_ugoira (
    media_id INTEGER PRIMARY KEY REFERENCES media(media_id) ON DELETE CASCADE,
    webm_size INTEGER NOT NULL,
    webm_mtime INTEGER NOT NULL,
    zip_relative TEXT NOT NULL,
    zip_key TEXT NOT NULL,
    zip_size INTEGER NOT NULL,
    zip_mtime INTEGER NOT NULL,
    sidecar_size INTEGER NOT NULL,
    sidecar_mtime INTEGER NOT NULL,
    frames TEXT NOT NULL
);
CREATE VIEW live_media_presentation AS
SELECT m.media_id, m.work_id, m.filesystem_file_name,
       CASE WHEN u.frames<>'' THEN 'animation'
            WHEN p.kind<>'' THEN p.kind
            WHEN lower(m.filesystem_file_name) LIKE '%.gif' THEN 'animation'
            ELSE m.filesystem_media_type END AS display_kind,
       p.duration_ms AS display_duration, p.probe_version,
       CASE WHEN u.frames<>'' THEN u.zip_relative END AS zip_relative,
       u.zip_key, u.zip_size, u.zip_mtime, u.sidecar_mtime AS zip_version, u.frames
FROM media m
LEFT JOIN live_media_properties p ON p.media_id=m.media_id
    AND p.source_size=m.filesystem_size AND p.source_mtime=m.filesystem_mtime_ns AND p.probe_version=__probe_version__
LEFT JOIN live_ugoira u ON u.media_id=m.media_id
    AND u.webm_size=m.filesystem_size AND u.webm_mtime=m.filesystem_mtime_ns
    AND EXISTS (SELECT 1 FROM live_scan_files f WHERE f.work_id=m.work_id
        AND f.key=u.zip_key AND f.size=u.zip_size AND f.mtime=u.zip_mtime)
    AND EXISTS (SELECT 1 FROM live_scan_files f WHERE f.work_id=m.work_id
        AND f.key=(SELECT w.relative_path_key FROM works w WHERE w.work_id=m.work_id)||char(92)||'metadata.json'
        AND f.size=u.sidecar_size AND f.mtime=u.sidecar_mtime);
ALTER TABLE live_work_sort ADD COLUMN has_animation INTEGER NOT NULL DEFAULT 0;
CREATE INDEX live_idx_sort_media_animation ON live_work_sort(platform_id,has_animation,published_sort DESC,work_id DESC);

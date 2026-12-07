-- PhotoCull D1 Migration 0002: Multi-source & multi-target support

ALTER TABLE clusters ADD COLUMN source_type TEXT NOT NULL DEFAULT 'onedrive'
  CHECK (source_type IN ('onedrive', 'ios_photos', 'android_media'));
ALTER TABLE clusters ADD COLUMN source_device_id TEXT NOT NULL DEFAULT '';
ALTER TABLE clusters ADD COLUMN target_provider TEXT NOT NULL DEFAULT 'gphotos'
  CHECK (target_provider IN ('gphotos', 'onedrive', 'none'));

CREATE INDEX IF NOT EXISTS idx_clusters_status_source
  ON clusters (status, source_type, source_device_id);

ALTER TABLE photos ADD COLUMN source_asset_id TEXT NOT NULL DEFAULT '';
ALTER TABLE photos ADD COLUMN source_status TEXT NOT NULL DEFAULT 'pending';
ALTER TABLE photos ADD COLUMN target_status TEXT NOT NULL DEFAULT 'pending';
ALTER TABLE photos ADD COLUMN target_item_id TEXT;

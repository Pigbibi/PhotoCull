from __future__ import annotations

import io
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path

from PIL import Image

from processor.config import Config
from processor.executor import execute_approved, scan_and_submit
from processor.gphotos import GooglePhotosClient
from processor.state_db import StateDB
from processor.worker_client import WorkerClient


class FakeOneDrive:
    def __init__(self) -> None:
        self.deleted: list[tuple[str, str]] = []
        self.staged: list[tuple[str, str, str]] = []
        self.downloads: list[str] = []

    def move_to_recycle_bin(self, item_id: str, etag: str = "") -> None:
        self.deleted.append((item_id, etag))

    def move_to_staging_folder(self, item_id: str, etag: str = "", staging_dir: str = "/_PhotoCull_Trash") -> None:
        self.staged.append((item_id, etag, staging_dir))

    def download_original(self, item_id: str) -> bytes:
        self.downloads.append(item_id)
        return b"RAW-JPEG-BYTES"


class FakeWorkerClient:
    def __init__(self, approved: list[dict]) -> None:
        self.approved = approved
        self.reported: list[tuple[str, dict]] = []

    def fetch_approved_clusters(self) -> list[dict]:
        return self.approved

    def report_cluster_result(self, cluster_id: str, payload: dict) -> dict:
        self.reported.append((cluster_id, payload))
        return {"ok": True}


class FakeGooglePhotos(GooglePhotosClient):
    def __init__(self) -> None:
        super().__init__(client_id="cid", client_secret="csec", refresh_token="rtok")
        self.raw_uploads: list[tuple[str, bytes]] = []
        self.posts: list[tuple[str, dict]] = []
        self._counter = 0

    def _upload_raw_bytes(self, filename: str, raw_bytes: bytes) -> str:
        self.raw_uploads.append((filename, raw_bytes))
        return f"tok_{len(self.raw_uploads)}"

    def _post_json(self, url: str, payload: dict) -> dict:
        self.posts.append((url, payload))
        if url.endswith("/v1/albums"):
            return {"id": "ALBUM_1"}
        self._counter += 1
        return {
            "newMediaItemResults": [
                {
                    "status": {"message": "Success"},
                    "mediaItem": {"id": f"GP_MEDIA_{self._counter}"},
                }
            ]
        }


def _make_cfg(db_path: Path, trash_mode: str = "recycle_bin") -> Config:
    return Config(
        ms_client_id="ms",
        ms_client_secret="",
        ms_tenant="consumers",
        ms_refresh_token="rt",
        onedrive_source_dirs=("/Pictures/Camera Roll",),
        onedrive_trash_mode=trash_mode,
        onedrive_staging_dir="/_PhotoCull_Trash",
        gphotos_enabled=True,
        google_client_id="gc",
        google_client_secret="gs",
        google_refresh_token="gr",
        ai_provider="gemini",
        ai_api_key="",
        ai_model="gemini-2.5-flash",
        ai_base_url="",
        worker_base_url="https://worker.example",
        processor_token="tok",
        burst_window_seconds=90,
        dhash_max_distance=12,
        include_singletons=True,
        local_state_db=db_path,
    )


def _seed_scanned(db: StateDB, item_id: str, path: str, name: str) -> None:
    db.upsert_scanned_item(
        onedrive_item_id=item_id,
        path=path,
        name=name,
        size_bytes=1024,
        etag='"etag"',
        sha256="",
        taken_at="2026-10-03T14:22:00Z",
        dhash="0000000000000000",
        status="submitted",
    )


class ExecutorTests(unittest.TestCase):
    def test_gphotos_two_step_upload_and_idempotent_skip(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            db = StateDB(Path(tmp) / "state.sqlite3")
            gp = FakeGooglePhotos()

            first = gp.upload_photo_idempotent(
                db,
                onedrive_item_id="OD_1",
                filename="IMG_001.jpg",
                raw_bytes=b"abc",
                album_title="2026-10 旅拍精选",
            )
            self.assertEqual(first["status"], "uploaded")
            self.assertEqual(first["media_item_id"], "GP_MEDIA_1")
            self.assertEqual(len(gp.raw_uploads), 1)
            self.assertEqual(len(gp.posts), 2)  # album create + batchCreate

            second = gp.upload_photo_idempotent(
                db,
                onedrive_item_id="OD_1",
                filename="IMG_001.jpg",
                raw_bytes=b"abc",
                album_title="2026-10 旅拍精选",
            )
            self.assertEqual(second["status"], "skipped")
            self.assertEqual(second["media_item_id"], "GP_MEDIA_1")
            self.assertEqual(len(gp.raw_uploads), 1)
            db.close()

    def test_execute_approved_recycle_bin_and_gphotos(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            db_path = Path(tmp) / "state.sqlite3"
            db = StateDB(db_path)
            _seed_scanned(db, "OD_TRASH", "/Pictures/Camera Roll/trash.jpg", "trash.jpg")
            cfg = _make_cfg(db_path, trash_mode="recycle_bin")
            onedrive = FakeOneDrive()
            gp = FakeGooglePhotos()
            worker = FakeWorkerClient(
                [
                    {
                        "id": "cl_1",
                        "album_name": "2026-10 旅拍精选",
                        "photos": [
                            {
                                "id": "ph_keep",
                                "onedrive_item_id": "OD_KEEP",
                                "onedrive_etag": '"etag-1"',
                                "onedrive_path": "/Pictures/Camera Roll/keep.jpg",
                                "filename": "keep.jpg",
                                "recommended_action": "keep",
                                "effective_action": "keep",
                                "onedrive_status": "pending",
                                "gphotos_status": "pending",
                            },
                            {
                                "id": "ph_trash",
                                "onedrive_item_id": "OD_TRASH",
                                "onedrive_etag": '"etag-2"',
                                "onedrive_path": "/Pictures/Camera Roll/trash.jpg",
                                "filename": "trash.jpg",
                                "recommended_action": "trash",
                                "effective_action": "trash",
                                "onedrive_status": "pending",
                                "gphotos_status": "pending",
                            },
                        ],
                    }
                ]
            )

            summary = execute_approved(cfg, db, onedrive, gp, worker)
            self.assertEqual(summary["trashed_count"], 1)
            self.assertEqual(summary["uploaded_count"], 1)
            self.assertEqual(summary["failed_count"], 0)
            self.assertEqual(onedrive.deleted, [("OD_TRASH", '"etag-2"')])
            self.assertEqual(onedrive.downloads, ["OD_KEEP"])

            cid, report = worker.reported[0]
            self.assertEqual(cid, "cl_1")
            self.assertEqual(report["status"], "completed")
            self.assertTrue(report["delete_previews"])
            db.close()

    def test_execute_approved_staging_folder_mode(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            db_path = Path(tmp) / "state.sqlite3"
            db = StateDB(db_path)
            _seed_scanned(db, "OD_TRASH_2", "/Pictures/Camera Roll/blur.jpg", "blur.jpg")
            cfg = _make_cfg(db_path, trash_mode="staging_folder")
            onedrive = FakeOneDrive()
            worker = FakeWorkerClient(
                [
                    {
                        "id": "cl_2",
                        "album_name": "2026-10 旅拍精选",
                        "photos": [
                            {
                                "id": "ph_trash",
                                "onedrive_item_id": "OD_TRASH_2",
                                "onedrive_etag": '"etag-9"',
                                "onedrive_path": "/Pictures/Camera Roll/blur.jpg",
                                "filename": "blur.jpg",
                                "recommended_action": "trash",
                                "effective_action": "trash",
                                "onedrive_status": "pending",
                                "gphotos_status": "pending",
                            }
                        ],
                    }
                ]
            )

            summary = execute_approved(cfg, db, onedrive, None, worker)
            self.assertEqual(summary["trashed_count"], 1)
            self.assertEqual(onedrive.staged, [("OD_TRASH_2", '"etag-9"', "/_PhotoCull_Trash")])
            self.assertEqual(worker.reported[0][1]["results"][0]["onedrive_status"], "staged")
            db.close()

    def test_refuses_delete_for_unknown_or_out_of_scope_items(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            db_path = Path(tmp) / "state.sqlite3"
            db = StateDB(db_path)
            _seed_scanned(db, "OD_OUTSIDE", "/Documents/tax.jpg", "tax.jpg")
            cfg = _make_cfg(db_path, trash_mode="recycle_bin")
            onedrive = FakeOneDrive()
            worker = FakeWorkerClient(
                [
                    {
                        "id": "cl_guard",
                        "album_name": "2026-10 旅拍精选",
                        "photos": [
                            {
                                "id": "ph_unknown",
                                "onedrive_item_id": "OD_UNSEEN",
                                "onedrive_etag": '"etag-u"',
                                "onedrive_path": "/Pictures/Camera Roll/unseen.jpg",
                                "filename": "unseen.jpg",
                                "recommended_action": "trash",
                                "effective_action": "trash",
                                "onedrive_status": "pending",
                                "gphotos_status": "pending",
                            },
                            {
                                "id": "ph_outside",
                                "onedrive_item_id": "OD_OUTSIDE",
                                "onedrive_etag": '"etag-o"',
                                "onedrive_path": "/Documents/tax.jpg",
                                "filename": "tax.jpg",
                                "recommended_action": "trash",
                                "effective_action": "trash",
                                "onedrive_status": "pending",
                                "gphotos_status": "pending",
                            },
                        ],
                    }
                ]
            )

            summary = execute_approved(cfg, db, onedrive, None, worker)
            self.assertEqual(summary["trashed_count"], 0)
            self.assertEqual(summary["failed_count"], 2)
            self.assertEqual(onedrive.deleted, [])
            self.assertEqual(onedrive.staged, [])
            self.assertEqual(worker.reported[0][1]["status"], "partial_failed")
            db.close()

    def test_worker_client_sets_explicit_user_agent_header(self) -> None:
        from unittest.mock import patch

        class FakeResp:
            def __enter__(self):
                return self

            def __exit__(self, *args):
                return False

            def read(self):
                return b'{"clusters":[]}'

        captured_headers = {}
        captured_urls = []

        def fake_urlopen(req, timeout=30):
            captured_urls.append(req.full_url)
            captured_headers.update({k.lower(): v for k, v in req.header_items()})
            return FakeResp()

        client = WorkerClient("https://photocull.example", "tok_123")
        with patch("urllib.request.urlopen", side_effect=fake_urlopen):
            res = client.fetch_approved_clusters()
        self.assertEqual(res, [])
        self.assertEqual(captured_urls, ["https://photocull.example/api/processor/approved?source_type=onedrive"])
        self.assertEqual(captured_headers.get("authorization"), "Bearer tok_123")
        self.assertEqual(captured_headers.get("user-agent"), "PhotoCull-Processor/1.0")

    def test_scan_and_submit_enforces_since_days_max_items_and_max_clusters(self) -> None:
        buf = io.BytesIO()
        Image.new("RGB", (64, 48), color=(40, 120, 200)).save(buf, format="JPEG")
        sample_jpeg = buf.getvalue()

        class FakeScanOneDrive:
            def __init__(self) -> None:
                self.preview_downloads: list[str] = []

            def list_photos_recursive(self, _dirs: tuple[str, ...]) -> list[dict]:
                return [
                    {
                        "id": "OLD_1",
                        "name": "old.jpg",
                        "path": "/Pictures/Camera Roll/old.jpg",
                        "size": 1000,
                        "etag": '"e0"',
                        "sha256": "",
                        "created_dt": "2026-01-01T10:00:00Z",
                    },
                    {
                        "id": "NEW_1",
                        "name": "new1.jpg",
                        "path": "/Pictures/Camera Roll/new1.jpg",
                        "size": 1000,
                        "etag": '"e1"',
                        "sha256": "",
                        "created_dt": "2026-12-01T10:00:00Z",
                    },
                    {
                        "id": "NEW_2",
                        "name": "new2.jpg",
                        "path": "/Pictures/Camera Roll/new2.jpg",
                        "size": 1000,
                        "etag": '"e2"',
                        "sha256": "",
                        "created_dt": "2026-12-02T10:00:00Z",
                    },
                    {
                        "id": "NEW_3",
                        "name": "new3.jpg",
                        "path": "/Pictures/Camera Roll/new3.jpg",
                        "size": 1000,
                        "etag": '"e3"',
                        "sha256": "",
                        "created_dt": "2026-12-02T18:00:00Z",
                    },
                ]

            def download_preview_or_content(self, item_id: str) -> bytes:
                self.preview_downloads.append(item_id)
                return sample_jpeg

        class FakeScanWorker:
            def __init__(self) -> None:
                self.previews: list[str] = []
                self.clusters: list[dict] = []

            def upload_preview(self, key: str, _data: bytes) -> dict:
                self.previews.append(key)
                return {"ok": True}

            def submit_cluster(self, payload: dict) -> dict:
                self.clusters.append(payload)
                return {"ok": True}

        with tempfile.TemporaryDirectory() as tmp:
            db_path = Path(tmp) / "state.sqlite3"
            db = StateDB(db_path)
            cfg = _make_cfg(db_path)
            od = FakeScanOneDrive()
            wk = FakeScanWorker()

            summary = scan_and_submit(
                cfg,
                db,
                od,
                wk,
                since_days=30,
                max_items=2,
                max_clusters=1,
                now_utc=datetime(2026, 12, 3, 0, 0, tzinfo=timezone.utc),
            )

            self.assertEqual(summary["scanned_remote"], 4)
            self.assertEqual(summary["skipped_old"], 1)
            self.assertEqual(summary["deferred_items"], 1)
            self.assertEqual(summary["submitted_clusters"], 1)
            self.assertEqual(summary["deferred_clusters"], 1)
            # Only the 2 newest recent items should have previews downloaded (never OLD_1 or NEW_1).
            self.assertEqual(od.preview_downloads, ["NEW_3", "NEW_2"])
            self.assertEqual(len(wk.clusters), 1)
            # Every submitted photo gets a review preview and a lasting thumbnail.
            preview_keys = [p["preview_key"] for p in wk.clusters[0]["photos"]]
            self.assertEqual(sorted(wk.previews), sorted(preview_keys + [f"thumbs/{k}" for k in preview_keys]))
            db.close()

    def test_config_defaults_skip_singletons_and_widen_dhash_distance(self) -> None:
        from unittest.mock import patch

        with patch.dict("os.environ", {}, clear=True):
            cfg = Config.from_env(dotenv_path=Path("/nonexistent/.env"))
        self.assertFalse(cfg.include_singletons)
        self.assertEqual(cfg.dhash_max_distance, 16)

    def test_scan_and_submit_skips_singletons_when_disabled(self) -> None:
        buf = io.BytesIO()
        Image.new("RGB", (64, 48), color=(40, 120, 200)).save(buf, format="JPEG")
        sample_jpeg = buf.getvalue()

        class FakeOneDrive:
            def list_photos_recursive(self, _dirs: tuple[str, ...]) -> list[dict]:
                return [
                    {
                        "id": "SINGLE_1",
                        "name": "single.jpg",
                        "path": "/Pictures/Camera Roll/single.jpg",
                        "size": 1000,
                        "etag": '"e1"',
                        "sha256": "",
                        "created_dt": "2026-12-01T10:00:00Z",
                    },
                    {
                        "id": "BURST_1",
                        "name": "burst1.jpg",
                        "path": "/Pictures/Camera Roll/burst1.jpg",
                        "size": 1000,
                        "etag": '"e2"',
                        "sha256": "",
                        "created_dt": "2026-12-02T10:00:00Z",
                    },
                    {
                        "id": "BURST_2",
                        "name": "burst2.jpg",
                        "path": "/Pictures/Camera Roll/burst2.jpg",
                        "size": 1000,
                        "etag": '"e3"',
                        "sha256": "",
                        "created_dt": "2026-12-02T10:00:10Z",
                    },
                ]

            def download_preview_or_content(self, _item_id: str) -> bytes:
                return sample_jpeg

        class FakeWorker:
            def __init__(self) -> None:
                self.previews: list[str] = []
                self.clusters: list[dict] = []

            def upload_preview(self, key: str, _data: bytes) -> dict:
                self.previews.append(key)
                return {"ok": True}

            def submit_cluster(self, payload: dict) -> dict:
                self.clusters.append(payload)
                return {"ok": True}

        with tempfile.TemporaryDirectory() as tmp:
            db_path = Path(tmp) / "state.sqlite3"
            db = StateDB(db_path)
            cfg = Config(
                **{**_make_cfg(db_path).__dict__, "include_singletons": False, "dhash_max_distance": 16}
            )
            wk = FakeWorker()
            summary = scan_and_submit(
                cfg,
                db,
                FakeOneDrive(),
                wk,
                since_days=30,
                max_items=10,
                max_clusters=10,
                now_utc=datetime(2026, 12, 3, 0, 0, tzinfo=timezone.utc),
            )
            self.assertEqual(summary["submitted_clusters"], 1)
            self.assertEqual(summary["submitted_photos"], 2)
            self.assertEqual(summary["skipped_singletons"], 1)
            self.assertEqual(len(wk.clusters), 1)
            self.assertEqual(len(wk.clusters[0]["photos"]), 2)
            self.assertEqual(db.get_scanned_item("SINGLE_1")["status"], "skipped_singleton")
            db.close()

    def test_scan_and_submit_settled_singletons_do_not_livelock_max_items(self) -> None:
        buf = io.BytesIO()
        Image.new("RGB", (64, 48), color=(40, 120, 200)).save(buf, format="JPEG")
        sample_jpeg = buf.getvalue()

        class FakeOneDrive:
            def __init__(self) -> None:
                self.downloads: list[str] = []

            def list_photos_recursive(self, _dirs: tuple[str, ...]) -> list[dict]:
                return [
                    {
                        "id": "SOLO_NEW_1",
                        "name": "solo1.jpg",
                        "path": "/Pictures/Camera Roll/solo1.jpg",
                        "size": 1000,
                        "etag": '"e1"',
                        "sha256": "",
                        "created_dt": "2026-12-02T12:00:00Z",
                    },
                    {
                        "id": "SOLO_NEW_2",
                        "name": "solo2.jpg",
                        "path": "/Pictures/Camera Roll/solo2.jpg",
                        "size": 1000,
                        "etag": '"e2"',
                        "sha256": "",
                        "created_dt": "2026-12-02T11:00:00Z",
                    },
                    {
                        "id": "OLDER_BURST_1",
                        "name": "b1.jpg",
                        "path": "/Pictures/Camera Roll/b1.jpg",
                        "size": 1000,
                        "etag": '"e3"',
                        "sha256": "",
                        "created_dt": "2026-12-01T10:00:00Z",
                    },
                    {
                        "id": "OLDER_BURST_2",
                        "name": "b2.jpg",
                        "path": "/Pictures/Camera Roll/b2.jpg",
                        "size": 1000,
                        "etag": '"e4"',
                        "sha256": "",
                        "created_dt": "2026-12-01T10:00:10Z",
                    },
                ]

            def download_preview_or_content(self, item_id: str) -> bytes:
                self.downloads.append(item_id)
                return sample_jpeg

        class FakeWorker:
            def __init__(self) -> None:
                self.clusters: list[dict] = []

            def upload_preview(self, _key: str, _data: bytes) -> dict:
                return {"ok": True}

            def submit_cluster(self, payload: dict) -> dict:
                self.clusters.append(payload)
                return {"ok": True}

        with tempfile.TemporaryDirectory() as tmp:
            db_path = Path(tmp) / "state.sqlite3"
            db = StateDB(db_path)
            cfg = Config(
                **{**_make_cfg(db_path).__dict__, "include_singletons": False, "dhash_max_distance": 16}
            )
            od = FakeOneDrive()
            wk = FakeWorker()
            now = datetime(2026, 12, 3, 0, 0, tzinfo=timezone.utc)

            # Batch 1 takes the 2 newest singletons; SOLO_NEW_1 is settled and marked skipped_singleton,
            # while boundary item SOLO_NEW_2 stays discovered so cross-batch bursts are not split.
            s1 = scan_and_submit(cfg, db, od, wk, since_days=30, max_items=2, max_clusters=5, now_utc=now)
            self.assertEqual(s1["submitted_clusters"], 0)
            self.assertEqual(s1["skipped_singletons"], 1)
            self.assertEqual(db.get_scanned_item("SOLO_NEW_1")["status"], "skipped_singleton")
            self.assertEqual(db.get_scanned_item("SOLO_NEW_2")["status"], "discovered")

            # Batch 2 skips SOLO_NEW_1 and advances into the older burst instead of livelocking.
            s2 = scan_and_submit(cfg, db, od, wk, since_days=30, max_items=3, max_clusters=5, now_utc=now)
            self.assertEqual(s2["skipped_existing"], 1)
            self.assertEqual(s2["submitted_clusters"], 1)
            self.assertEqual(s2["submitted_photos"], 2)
            self.assertEqual(db.get_scanned_item("SOLO_NEW_2")["status"], "skipped_singleton")
            db.close()

    def test_worker_client_state_db_download_and_upload(self) -> None:
        import urllib.error
        from unittest.mock import patch

        class FakeResp:
            def __init__(self, payload: bytes) -> None:
                self._payload = payload

            def __enter__(self):
                return self

            def __exit__(self, *args):
                return False

            def read(self) -> bytes:
                return self._payload

        client = WorkerClient("https://photocull.example", "tok_123")

        def raise_404(req, timeout=30):
            raise urllib.error.HTTPError(req.full_url, 404, "Not Found", {}, None)

        with patch("urllib.request.urlopen", side_effect=raise_404):
            self.assertIsNone(client.download_state_db())

        sqlite_payload = b"SQLite format 3\x00test"
        with patch("urllib.request.urlopen", return_value=FakeResp(sqlite_payload)):
            self.assertEqual(client.download_state_db(), sqlite_payload)

        captured: dict = {}

        def fake_put(req, timeout=30):
            captured["method"] = req.get_method()
            captured["url"] = req.full_url
            captured["data"] = req.data
            return FakeResp(b'{"ok":true,"bytes":20}')

        with patch("urllib.request.urlopen", side_effect=fake_put):
            res = client.upload_state_db(sqlite_payload)
        self.assertEqual(res["ok"], True)
        self.assertEqual(captured["method"], "PUT")
        self.assertEqual(captured["url"], "https://photocull.example/api/processor/state-db")
        self.assertEqual(captured["data"], sqlite_payload)


if __name__ == "__main__":
    unittest.main()

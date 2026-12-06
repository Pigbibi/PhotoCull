from __future__ import annotations

import io
import json
import unittest
import urllib.error
from unittest.mock import patch

from processor.onedrive import OneDriveClient, OneDriveError


class _FakeResp:
    def __init__(self, payload: dict):
        self._raw = json.dumps(payload).encode("utf-8")

    def read(self) -> bytes:
        return self._raw

    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc, tb):
        return False


class OneDriveClientRetryTests(unittest.TestCase):
    def _client(self) -> OneDriveClient:
        cli = OneDriveClient(
            client_id="client-id",
            client_secret="",
            tenant="consumers",
            refresh_token="refresh-token",
        )
        cli._access_token = "tok"
        return cli

    def test_get_retries_transient_url_error(self) -> None:
        cli = self._client()
        calls = {"n": 0}

        def fake_urlopen(req, timeout=60):
            calls["n"] += 1
            if calls["n"] < 3:
                raise urllib.error.URLError("Temporary failure in name resolution")
            return _FakeResp({"value": []})

        with patch("urllib.request.urlopen", side_effect=fake_urlopen), patch("time.sleep"):
            data = cli._request("GET", "https://graph.microsoft.com/v1.0/me/drive/root/children")
        self.assertEqual(data, {"value": []})
        self.assertEqual(calls["n"], 3)

    def test_get_retries_transient_token_refresh_error(self) -> None:
        cli = self._client()
        cli._access_token = None
        calls = {"n": 0}

        def fake_urlopen(req, timeout=60):
            calls["n"] += 1
            if calls["n"] == 1:
                raise urllib.error.URLError("Temporary failure in name resolution")
            if "oauth2/v2.0/token" in req.full_url:
                return _FakeResp({"access_token": "fresh-tok"})
            return _FakeResp({"ok": True})

        with patch("urllib.request.urlopen", side_effect=fake_urlopen), patch("time.sleep"):
            data = cli._request("GET", "https://graph.microsoft.com/v1.0/me/drive/root/children")
        self.assertEqual(data, {"ok": True})
        self.assertEqual(calls["n"], 3)

    def test_delete_never_retries_url_error(self) -> None:
        cli = self._client()
        calls = {"n": 0}

        def fake_urlopen(req, timeout=60):
            calls["n"] += 1
            raise urllib.error.URLError("network down")

        with patch("urllib.request.urlopen", side_effect=fake_urlopen), patch("time.sleep"):
            with self.assertRaises(OneDriveError):
                cli._request("DELETE", "https://graph.microsoft.com/v1.0/me/drive/items/abc")
        self.assertEqual(calls["n"], 1)


    def test_get_retries_429_and_503_http_errors(self) -> None:
        cli = self._client()
        calls = {"n": 0}

        def fake_urlopen(req, timeout=60):
            calls["n"] += 1
            if calls["n"] == 1:
                raise urllib.error.HTTPError(req.full_url, 429, "Too Many Requests", {}, io.BytesIO(b"rate limit"))
            if calls["n"] == 2:
                raise urllib.error.HTTPError(req.full_url, 503, "Service Unavailable", {}, io.BytesIO(b"busy"))
            return _FakeResp({"value": [1]})

        with patch("urllib.request.urlopen", side_effect=fake_urlopen), patch("time.sleep"):
            data = cli._request("GET", "https://graph.microsoft.com/v1.0/me/drive/root/children")
        self.assertEqual(data, {"value": [1]})
        self.assertEqual(calls["n"], 3)

    def test_401_on_final_attempt_raises_instead_of_returning_none(self) -> None:
        cli = self._client()
        calls = {"n": 0}

        def fake_urlopen(req, timeout=60):
            calls["n"] += 1
            if calls["n"] < 4:
                raise urllib.error.URLError("Temporary failure in name resolution")
            raise urllib.error.HTTPError(req.full_url, 401, "Unauthorized", {}, io.BytesIO(b"expired"))

        with patch("urllib.request.urlopen", side_effect=fake_urlopen), patch("time.sleep"):
            with self.assertRaises(OneDriveError):
                cli._request("GET", "https://graph.microsoft.com/v1.0/me/drive/root/children")
        self.assertEqual(calls["n"], 4)

if __name__ == "__main__":
    unittest.main()

"""네트워크와 로컬 설정 없이 호출 기록 대조 규칙을 검증한다."""

from unittest import TestCase
from unittest.mock import patch

from eval.verify_cloud import check, reader


class TraceComparisonTest(TestCase):
    def test_missing_key_prevents_remote_access(self):
        with (patch("eval.verify_cloud.Path.is_file", return_value=False),
              patch("eval.verify_cloud.build_opener") as client):
            for key in ("LANGFUSE_PUBLIC_KEY", "LANGFUSE_SECRET_KEY"):
                with patch.dict("os.environ", {key: "local"}, clear=True):
                    with self.assertRaises(SystemExit):
                        reader()
            client.assert_not_called()

    def test_checks_versioned_metadata_and_still_accepts_historical_rows(self):
        metadata = dict(run_id="run", method="A2", data_origin="TEAM_SYNTHETIC", prompt_name="itinerary-conditions",
                        prompt_version=2, prompt_source="LANGFUSE", prompt_hash="hash")
        row = dict(trace_id="a" * 32, run_id="run", method="A2", mode="LIVE", score_names="",
                   model="mock", phases="INTERPRET:1:2:0:0:SUCCESS:hash")
        step = dict(traceId=row["trace_id"], metadata=metadata, type="GENERATION", name="INTERPRET",
                    inputUsage=1, outputUsage=2, model="mock", startTime="2026-01-01", endTime="2026-01-01")

        def read(path):
            return [step] if path.startswith("v2/observations?") else []

        self.assertEqual(check(row, read)[-1], [])
        row.update({key: str(value) for key, value in metadata.items() if key.startswith("prompt_")})
        self.assertEqual(check(row, read)[-1], [])
        for field in ("prompt_name", "prompt_version", "prompt_source", "prompt_hash"):
            self.assertEqual(check({**row, field: "wrong"}, read)[-1], [field])

"""DEV CSV와 Langfuse Cloud를 대조한다. 입력·출력·계정 정보는 요청하지 않는다."""

import argparse
import base64
import csv
from datetime import datetime
import json
import math
import os
from pathlib import Path
import re
import time
from urllib.error import HTTPError, URLError
from urllib.request import HTTPRedirectHandler, Request, build_opener
from uuid import UUID


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def reader():
    settings = {}
    if Path(".env").is_file():
        for line in Path(".env").read_text(encoding="utf-8-sig").splitlines():
            key, _, value = line.partition("=")
            if key.startswith("LANGFUSE_"):
                settings[key] = value.strip().strip("\"'")
    settings.update(os.environ)
    base = settings.get("LANGFUSE_BASE_URL", "https://cloud.langfuse.com").rstrip("/")
    if base not in {"https://" + prefix + "cloud.langfuse.com" for prefix in ("", "us.", "jp.", "hipaa.")}:
        raise SystemExit("Langfuse 리전을 확인하세요.")
    public_key = settings.get("LANGFUSE_PUBLIC_KEY", "").strip().strip("\"'")
    secret_key = settings.get("LANGFUSE_SECRET_KEY", "").strip().strip("\"'")
    if not public_key or not secret_key:
        raise SystemExit("Langfuse 키가 없어 원격 조회를 생략합니다.")
    auth = public_key + ":" + secret_key
    headers = {"Authorization": "Basic " + base64.b64encode(auth.encode()).decode()}
    client = build_opener(NoRedirect())

    def read(path):
        request = Request(base + "/api/public/" + path, headers=headers)
        with client.open(request, timeout=10) as response:
            return json.load(response)["data"]

    return read


def check(row, read):
    trace = row["trace_id"]
    if not re.fullmatch("[a-f0-9]{32}", trace):
        raise ValueError("trace")
    steps = read(f"v2/observations?traceId={trace}&fields=core,basic,metadata,model,usage")
    scores = read(f"v3/scores?traceId={trace}&fields=core,details,subject")
    errors = []
    if not steps or any(s["traceId"] != trace or s["metadata"].get("run_id") != row["run_id"]
                        or s["metadata"].get("method") != row["method"]
                        or s["metadata"].get("data_origin") != "TEAM_SYNTHETIC" for s in steps):
        errors.append("trace")
    expected = set(filter(None, row["score_names"].split("|")))
    if len(scores) != len(expected) or {s["name"] for s in scores} != expected:
        errors.append("score_names")
    for score in scores:
        meta = score.get("metadata") or {}
        name = score["name"]
        if (score.get("subject") != {"kind": "trace", "id": trace}
                or any(meta.get(k) != row[k] for k in ("run_id", "method", "scenario_id"))
                or str(meta.get("repeat")) != row["repeat"]
                or not row.get(name) or not math.isclose(float(row[name]), float(score["value"]), abs_tol=1e-8)):
            errors.append(name)
    generations = [s for s in steps if s["type"] == "GENERATION"]
    duration_diff = []
    for phase in filter(None, row["phases"].split("|")):
        purpose, inputs, outputs, _, latency, status, prompt = phase.split(":")
        match = next((s for s in generations if s["name"] == purpose
                      and s["metadata"].get("prompt_hash") == prompt and s["model"] == row["model"]
                      and int(s.get("inputUsage") or 0) == int(inputs)
                      and int(s.get("outputUsage") or 0) == int(outputs)), None)
        if match is None:
            errors.append(purpose)
            continue
        generations.remove(match)
        if row.get("prompt_version"):
            meta = match["metadata"]
            for field in ("prompt_name", "prompt_version", "prompt_source", "prompt_hash"):
                if str(meta.get(field)) != row[field]:
                    errors.append(field)
        elapsed = datetime.fromisoformat(match["endTime"]) - datetime.fromisoformat(match["startTime"])
        duration_diff.append(round(int(latency) - 1000 * elapsed.total_seconds()))
        if status == "FAILED" and match.get("level") != "ERROR":
            errors.append("generation_error")
        if status == "INVALID_OUTPUT" and not any(s["name"] == "validate" and s["level"] == "ERROR" for s in steps):
            errors.append("validation_error")
    if row["mode"] == "LIVE" and generations:
        errors.append("extra_generation")
    return len(steps), len(scores), duration_diff, errors


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run_id", type=UUID)
    parser.add_argument("--trace", action="append", help="이전 조회에서 확인하지 못한 trace_id만 다시 조회")
    args = parser.parse_args()
    read = reader()
    with Path(f"eval/results/{args.run_id}.csv").open(encoding="utf-8-sig", newline="") as source:
        rows = list(csv.DictReader(source))
    if args.trace:
        rows = [r for r in rows if r["trace_id"] in args.trace]
        if len(rows) != len(set(args.trace)):
            raise SystemExit("CSV에 없는 추적 ID")
    total_steps = total_scores = failed = skipped = 0
    for row in rows:
        if row["run_id"] != str(args.run_id) or row["run_purpose"] != "DEV":
            raise SystemExit("DEV 실행 ID 불일치")
        if not row["trace_id"]:
            print(row["scenario_id"], row["method"], row["status"], "NO_TRACE")
            if row["status"] == "STOPPED" and not row["score_names"] and not row["phases"]:
                skipped += 1
            else:
                failed += 1
            continue
        # Hobby 프로젝트의 분당 조회량을 고려한다. 쓰기나 모델 호출은 수행하지 않는다.
        time.sleep(4)
        for delay in (0, 4, 12):
            time.sleep(delay)
            try:
                steps, scores, diff, errors = check(row, read)
            except (HTTPError, URLError, TimeoutError) as exc:
                steps, scores, diff, errors = 0, 0, [], [getattr(exc, "code", "network")]
                if isinstance(exc, HTTPError) and exc.code == 429 and delay < 12:
                    time.sleep(min(int(exc.headers.get("Retry-After", "60")), 65))
            if not errors:
                break
        print(row["scenario_id"], row["method"], row["trace_id"], steps, scores, diff, errors or "OK", flush=True)
        total_steps += steps
        total_scores += scores
        failed += bool(errors)
    print("observations", total_steps, "scores", total_scores, "mismatches", failed, "not_started", skipped)
    raise SystemExit(int(failed != 0))


if __name__ == "__main__":
    main()

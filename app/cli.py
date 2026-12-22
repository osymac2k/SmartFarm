"""명령행 도구.

  python -m app.cli initdb            스키마 생성 + 기준정보 적재
  python -m app.cli seed --hours 24   차트용 과거 계측값 생성
  python -m app.cli tick              제어 엔진 1회 실행
  python -m app.cli run --interval 10 제어 엔진 상시 실행(서버 없이)
  python -m app.cli status            현재 상태 요약 출력
  python -m app.cli serve             웹 서버 실행
  python -m app.cli set-password      로그인 비밀번호 변경
"""

from __future__ import annotations

import argparse
import getpass
import json
import logging
import time
from datetime import timedelta

from .auth import DEMO_PASSWORD
from .config import settings
from .db import Database, get_db, set_db
from .main import bootstrap_database
from .repositories import sessions as session_repo
from .repositories import sites as site_repo
from .security import hash_password
from .services.alarms import AlarmService
from .services.dashboard import DashboardService
from .services.engine import ControlEngine
from .services.simulator import SensorSimulator, WeatherSimulator
from .timeutil import to_iso, utcnow

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)-7s %(message)s")
log = logging.getLogger("smartfarm.cli")


def cmd_initdb(args: argparse.Namespace, db: Database) -> None:
    db.init_schema()
    if args.force or not db.is_seeded():
        db.load_seed()
        log.info("기준정보 시드를 적재했습니다.")
    log.info("DB 준비 완료: %s", db.path)


def cmd_seed(args: argparse.Namespace, db: Database) -> None:
    count = SensorSimulator(db).backfill(hours=args.hours, step_minutes=args.step)
    WeatherSimulator(db).tick()
    alarms = AlarmService(db).backfill(start_iso=to_iso(utcnow() - timedelta(hours=args.hours)))
    ControlEngine(db, simulate=False).tick()
    log.info("계측값 %d건, 알람 %d건을 생성했습니다 (최근 %d시간).", count, alarms, args.hours)


def _simulate_option(args: argparse.Namespace) -> bool | None:
    """--no-simulate 가 없으면 SMARTFARM_SIMULATOR 설정을 따른다."""
    return False if args.no_simulate else None


def cmd_tick(args: argparse.Namespace, db: Database) -> None:
    engine = ControlEngine(db, simulate=_simulate_option(args))
    print(json.dumps(engine.tick(), ensure_ascii=False, indent=2))


def cmd_run(args: argparse.Namespace, db: Database) -> int | None:
    if args.interval * 3 > settings.stale_limit_seconds:
        log.error("주기를 이렇게 길게 하려면 --interval 대신 SMARTFARM_TICK_SECONDS=%d 로 실행하세요.", args.interval)
        return 1
    engine = ControlEngine(db, tick_seconds=args.interval, simulate=_simulate_option(args))
    engine.start()
    log.info("제어 엔진 실행 중 (Ctrl+C 로 종료)")
    try:
        while True:
            time.sleep(1)
    except KeyboardInterrupt:
        engine.stop()


def cmd_status(args: argparse.Namespace, db: Database) -> None:
    service = DashboardService(db)
    payload = {
        "status": service.health(),
        "counts": service.counts(),
        "today": service.today_summary(),
        "sensors": [
            {"name": row["name"], "value": row["display"]} for row in service.sensors()["all"]
        ],
    }
    print(json.dumps(payload, ensure_ascii=False, indent=2))


def cmd_set_password(args: argparse.Namespace, db: Database) -> int:
    user = site_repo.get_user(db, args.username)
    if user is None:
        log.error("계정을 찾을 수 없습니다: %s", args.username)
        return 1
    password = getpass.getpass("새 비밀번호(8자 이상): ")
    if len(password) < 8 or password == DEMO_PASSWORD:
        log.error("8자 이상이고 데모 비밀번호와 다른 값을 입력하세요.")
        return 1
    if password != getpass.getpass("한 번 더 입력: "):
        log.error("두 입력이 다릅니다.")
        return 1
    session_repo.set_password(db, user["id"], hash_password(password))
    log.info("%s 계정의 비밀번호를 바꿨습니다. 기존 로그인은 모두 해제됩니다.", args.username)
    return 0


def cmd_serve(args: argparse.Namespace, db: Database) -> None:
    import uvicorn

    uvicorn.run("app.main:app", host=args.host, port=args.port, reload=args.reload, proxy_headers=False)


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(prog="smartfarm", description="스마트팜 관제 시스템 CLI")
    parser.add_argument("--db", dest="db_path", default=None, help="SQLite 파일 경로")
    sub = parser.add_subparsers(dest="command", required=True)

    p_init = sub.add_parser("initdb", help="스키마 생성 및 기준정보 적재")
    p_init.add_argument("--force", action="store_true", help="이미 적재되어 있어도 시드 재실행")
    p_init.set_defaults(func=cmd_initdb)

    p_seed = sub.add_parser("seed", help="차트용 과거 계측값 생성")
    p_seed.add_argument("--hours", type=int, default=24)
    p_seed.add_argument("--step", type=int, default=10, help="생성 간격(분)")
    p_seed.set_defaults(func=cmd_seed)

    p_tick = sub.add_parser("tick", help="제어 엔진 1회 실행")
    p_tick.add_argument("--no-simulate", action="store_true", help="센서 시뮬레이터를 끈다")
    p_tick.set_defaults(func=cmd_tick)

    p_run = sub.add_parser("run", help="제어 엔진 상시 실행")
    p_run.add_argument("--interval", type=int, default=settings.tick_seconds)
    p_run.add_argument("--no-simulate", action="store_true", help="센서 시뮬레이터를 끈다")
    p_run.set_defaults(func=cmd_run)

    p_status = sub.add_parser("status", help="현재 상태 요약")
    p_status.set_defaults(func=cmd_status)

    p_password = sub.add_parser("set-password", help="로그인 비밀번호 변경")
    p_password.add_argument("--username", default="evk0402")
    p_password.set_defaults(func=cmd_set_password)

    p_serve = sub.add_parser("serve", help="웹 서버 실행")
    p_serve.add_argument("--host", default=settings.host)
    p_serve.add_argument("--port", type=int, default=settings.port)
    p_serve.add_argument("--reload", action="store_true")
    p_serve.set_defaults(func=cmd_serve)

    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    db = Database(args.db_path) if args.db_path else get_db()
    set_db(db)
    if args.command != "initdb":  # 이전 버전의 DB 도 어느 명령으로 열든 새 구조로 맞춘다
        bootstrap_database(db)
    return args.func(args, db) or 0


if __name__ == "__main__":
    raise SystemExit(main())

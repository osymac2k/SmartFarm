"""FastAPI 애플리케이션 진입점."""

from __future__ import annotations

import logging
from contextlib import asynccontextmanager

from fastapi import FastAPI
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles

from . import __version__
from .api import router
from .config import WEB_DIR, settings
from .db import Database, get_db, set_db
from .services.engine import ControlEngine

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s %(levelname)-7s %(name)s | %(message)s",
)
log = logging.getLogger("smartfarm")

_engine: ControlEngine | None = None


def get_engine() -> ControlEngine | None:
    return _engine


def bootstrap_database(db: Database) -> None:
    """스키마를 만들고 비어 있으면 기준정보를 적재한다."""
    db.init_schema()
    if not db.is_seeded():
        log.info("기준정보 시드 적재")
        db.load_seed()


@asynccontextmanager
async def lifespan(app: FastAPI):
    global _engine
    db = get_db()
    bootstrap_database(db)

    options = app.state.engine_options
    if options["enabled"]:
        _engine = ControlEngine(db, simulate=options["simulate"])
        if options["autostart"]:
            _engine.tick()  # 기동 직후 1회 수집하여 화면이 비지 않도록 한다
            _engine.start()
    try:
        yield
    finally:
        if _engine is not None:
            _engine.stop()
            _engine = None


def create_app(
    db: Database | None = None,
    *,
    engine: bool | None = None,
    simulate: bool | None = None,
    autostart: bool = True,
) -> FastAPI:
    """애플리케이션 생성.

    engine/simulate/autostart 는 테스트에서 백그라운드 동작을 끄기 위해 사용한다.
    """
    if db is not None:
        set_db(db)

    app = FastAPI(
        title="스마트팜 관제 시스템",
        description="온실 센서 모니터링과 자동/일정 제어를 제공하는 스마트팜 관제 API",
        version=__version__,
        lifespan=lifespan,
    )
    app.state.engine_options = {
        "enabled": settings.engine_enabled if engine is None else engine,
        "simulate": settings.simulator_enabled if simulate is None else simulate,
        "autostart": autostart,
    }
    app.include_router(router)

    static_dir = WEB_DIR / "static"
    if static_dir.exists():
        app.mount("/static", StaticFiles(directory=str(static_dir)), name="static")

    @app.get("/", include_in_schema=False)
    def index() -> FileResponse:
        return FileResponse(str(WEB_DIR / "index.html"))

    return app


app = create_app()


def main() -> None:
    import uvicorn

    uvicorn.run("app.main:app", host=settings.host, port=settings.port, reload=False)


if __name__ == "__main__":
    main()

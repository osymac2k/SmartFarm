# 스마트팜 관제 앱 (Android)

Python / Java 로 만든 스마트팜 관제 서버에 붙는 안드로이드 클라이언트입니다.
현장에서 휴대폰으로 센서 현황을 보고, 장비를 제어하고, 자동·일정 제어 사용여부를 바꿉니다.

## 화면

| 탭 | 내용 |
| --- | --- |
| 대시보드 | 현재 기상·3일 예보, 빠른 제어(탭 한 번으로 열림/닫힘), 외부·내부 센서 타일, 금일 요약, 주요 요약, 오늘 제어 로그 |
| 제어 | 장비 수동 제어(열림/닫힘·켜기/끄기·전환), 자동 제어 목록(조건 표시 + 사용 스위치), 일정 제어 목록(일정·다음 실행 + 사용 스위치) |
| 차트 | 센서 선택, 구간 선택(6·12·24시간/7일), 라인 차트와 평균·최저·최고·표본 수 |
| 알람 | 미확인 알람 수, 일괄 확인, 알람 목록, 공지사항 |
| 설정 | 서버 주소·사용자·자동 새로고침 주기, 연결 테스트, 서버 제어 엔진 즉시 실행 |

상단 바에는 사업장 이름, 서버 시각, 시스템 상태(정상/수신지연)를 표시하고,
하단 알람 탭에는 미확인 알람 수 배지가 붙습니다.

## 구성

```
android/
├── settings.gradle.kts        :app + :core 멀티 모듈
├── gradle/libs.versions.toml  버전 카탈로그
├── core/                      순수 Kotlin(JVM) 모듈 — 안드로이드 의존성 없음
│   └── src/main/kotlin/kr/smartfarm/core/
│       ├── model/Dtos.kt          서버 REST 응답 모델(snake_case 매핑)
│       ├── net/SmartFarmApi.kt    Retrofit API 정의
│       ├── net/ApiClient.kt       OkHttp/Retrofit 생성, 서버 주소 동적 교체
│       ├── SmartFarmRepository.kt Result 래핑, 서버 오류 detail 메시지 변환
│       └── format/Formats.kt      UTC → 사업장 표준시 표기, 센서 값/상태 표기
└── app/                       안드로이드 모듈 (Jetpack Compose)
    └── src/main/kotlin/kr/smartfarm/android/
        ├── data/              설정(DataStore), 대시보드 폴링 저장소, 수동 DI
        ├── ui/theme/          웹 대시보드와 동일한 다크 팔레트
        ├── ui/common/         카드·배지·상태 표시 등 공통 컴포넌트, 공통 뷰모델
        ├── ui/dashboard/  ui/control/  ui/chart/  ui/alarm/  ui/settings/
        └── MainActivity.kt
```

### 데이터 흐름

* `DashboardStore` 가 `/api/dashboard` 를 **한 번만** 주기적으로 조회하고, 대시보드·제어·알람 화면이 같은 상태를 공유합니다.
  화면이 하나도 보이지 않으면 폴링이 자동으로 멈춥니다(`SharingStarted.WhileSubscribed`).
* 제어(토글·스위치)에 성공하면 즉시 다시 조회해 화면 상태를 서버와 맞춥니다.
* 네트워크가 끊겨도 마지막으로 받은 화면은 유지하고 상단에 경고만 띄웁니다.
* 서버 오류는 응답 본문의 `{"detail": ...}` 를 그대로 스낵바로 보여줍니다.

## 빌드 / 실행

Android Studio(Ladybug 이상)에서 `android/` 폴더를 열고 실행하거나, 명령행에서:

```bash
cd android
./gradlew :app:assembleDebug          # APK 빌드 (app/build/outputs/apk/debug/)
./gradlew installDebug                # 연결된 기기에 설치
./gradlew :core:test                  # 통신/파싱/표기 단위 테스트
```

요구 사항: JDK 17 이상, Android SDK 35, minSdk 26(Android 8.0).

### 서버 주소 설정

앱을 처음 실행하면 설정 탭에서 서버 주소를 지정합니다.

| 실행 환경 | 주소 예시 |
| --- | --- |
| 안드로이드 에뮬레이터 + 개발 PC 서버 | `http://10.0.2.2:8000` (Java 서버는 `:8080`) |
| 같은 와이파이의 실제 기기 | `http://192.168.0.10:8000` |
| 외부 공개 | `https://farm.example.com` |

`http://192.168.0.10:8000` 처럼 스킴을 빼고 입력해도 자동으로 보정합니다.
농장 내부망은 대부분 http 이므로 `network_security_config.xml` 에서 평문 통신을 허용해 두었고,
외부에 공개할 때는 https 를 쓰고 이 예외를 지우면 됩니다.

## 테스트

`:core` 모듈에 17건의 단위 테스트가 있습니다.

```bash
./gradlew :core:test
```

* **응답 파싱** — 실제 서버 응답을 저장한 `dashboard.json` / `readings.json` 으로 모델 매핑 검증
  (사업장 이름, 센서 8개, 자동제어 7건, 일정제어 19건, 조건 문자열 `감우 = 비안옴 | 온도1 > 30` 등)
* **HTTP 경로** — MockWebServer 로 실제 요청을 받아 경로·메서드·본문 확인
  (`GET /api/dashboard?username=...`, `POST /api/devices/4/toggle?actor=...`, `PATCH /api/automations/1/enabled`)
* **오류 처리** — 400 응답의 `detail` 메시지 전달, 서버 미기동 시 연결 오류 메시지
* **표기 규칙** — UTC → Asia/Seoul 변환, 센서 값·추세 기호·서버 주소 보정

## 서버 준비

앱은 기존 관제 서버의 REST API 를 그대로 사용합니다. 서버를 먼저 띄워 주세요.

```bash
# Python 버전 (저장소 루트)
python -m app.cli initdb && python -m app.cli seed --hours 24
SMARTFARM_HOST=0.0.0.0 python -m app.cli serve     # 8000 포트

# 또는 Java 버전
cd java && mvn package && java -jar target/smartfarm.jar   # 8080 포트
```

기기에서 접속하려면 서버가 `0.0.0.0` 으로 바인딩되어 있고 PC 방화벽에서 해당 포트가 열려 있어야 합니다.

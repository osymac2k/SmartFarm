# 스마트팜 관제 앱 (iOS)

Python / Java 로 만든 스마트팜 관제 서버에 붙는 iOS 클라이언트입니다.
안드로이드 앱과 같은 기능·화면 구성을 SwiftUI 로 구현했습니다.

## 화면

| 탭 | 내용 |
| --- | --- |
| 대시보드 | 현재 기상·3일 예보, 빠른 제어(탭 한 번으로 열림/닫힘), 외부·내부 센서 타일, 금일 요약, 주요 요약, 오늘 제어 로그 |
| 제어 | 장비 수동 제어(열림/닫힘·켜기/끄기·전환), 자동 제어 목록(조건 + 사용 스위치), 일정 제어 목록(일정·다음 실행 + 사용 스위치) |
| 차트 | 센서 선택, 구간 선택(6·12·24시간/7일), Swift Charts 라인/영역 차트와 평균·최저·최고·표본 수 |
| 알람 | 미확인 알람 수, 일괄 확인, 알람 목록, 공지사항 |
| 설정 | 서버 주소·사용자·자동 새로고침 주기, 연결 테스트, 서버 제어 엔진 즉시 실행 |

상단 바에 사업장 이름·서버 시각·시스템 상태(정상/수신지연)를 표시하고, 알람 탭에는 미확인 배지가 붙습니다.

## 구성

```
ios/
├── Package.swift              SmartFarmKit 만 따로 빌드·테스트하는 SwiftPM 패키지
├── SmartFarm.xcodeproj        Xcode 프로젝트 (이 파일을 열면 된다)
├── project.yml                XcodeGen 프로젝트 정의 (프로젝트를 다시 만들 때만 사용)
├── SmartFarmKit/              통신·모델·표기 계층 (Foundation 만 사용)
│   ├── Models.swift               서버 응답 모델(Codable, 값이 없어도 기본값으로 디코딩)
│   ├── SmartFarmClient.swift      URLSession 기반 REST 클라이언트, 오류 detail 메시지 변환
│   ├── Formats.swift              UTC → 사업장 표준시 표기, 센서 값·상태·추세 표기
│   └── AppSettings.swift          UserDefaults 설정 저장
├── SmartFarm/                 SwiftUI 앱
│   ├── SmartFarmApp.swift         앱 진입점, 탭 구성, 공통 상단 바, 상태 분기
│   ├── AppModel.swift             @Observable 전역 상태(폴링·제어·설정)
│   ├── Theme.swift                웹 대시보드와 동일한 다크 팔레트, SF Symbols 매핑
│   ├── Components.swift           카드·배지·센서 타일 등 공통 뷰
│   ├── DashboardView.swift  ControlView.swift  ChartView.swift  AlarmView.swift  SettingsView.swift
│   └── Info.plist
└── Tests/SmartFarmKitTests/   XCTest (응답 파싱·요청 경로·오류 처리·표기 규칙)
```

`SmartFarmKit` 소스는 **앱 타깃에 함께 컴파일**되고, 동시에 `Package.swift` 로 따로 테스트할 수 있습니다.
앱 파일들은 `#if canImport(SmartFarmKit)` 로 조건부 import 하므로, 패키지를 별도 모듈로 링크해도 그대로 동작합니다.

### 데이터 흐름

* `AppModel` 이 `/api/dashboard` 를 한 곳에서만 폴링하고 모든 탭이 같은 데이터를 봅니다.
  앱이 백그라운드로 가면(`scenePhase`) 폴링을 멈춥니다.
* 제어(빠른 제어·스위치)에 성공하면 즉시 다시 조회해 서버 상태와 화면을 맞춥니다.
* 통신이 끊겨도 마지막으로 받은 화면은 유지하고 상단에 경고만 띄웁니다.
* 서버 오류는 응답 본문의 `{"detail": ...}` 를 그대로 토스트로 보여줍니다.

## 빌드 / 실행

```bash
open ios/SmartFarm.xcodeproj
```

1. 상단에서 **SmartFarm** 스킴과 시뮬레이터를 고르고 ⌘R 로 실행합니다.
2. 실제 기기에서 실행할 때 쓰는 서명 Team 은 프로젝트에 들어 있습니다. 다른 계정이면 Signing & Capabilities 에서 바꿉니다.
   Bundle ID 가 이미 사용 중이라고 나오면 `kr.smartfarm.ios` 를 다른 값으로 바꿉니다.

새 Xcode 프로젝트를 만들어 파일을 옮기지 마세요. 템플릿이 만든 `ContentView.swift` 와
`<이름>App.swift` 가 이 앱의 파일과 섞여 `Invalid redeclaration` 이나 `@main` 중복 오류가 납니다.

프로젝트 파일이 열리지 않으면 `brew install xcodegen && cd ios && xcodegen generate` 로 다시 만들 수 있습니다.

요구 사항: Xcode 15.3 이상, iOS 17.0+.

### 서버 주소 설정

앱을 처음 실행하면 설정 탭에서 서버 주소를 지정합니다.

| 실행 환경 | 주소 예시 |
| --- | --- |
| iOS 시뮬레이터 + 맥에서 띄운 서버 | `http://127.0.0.1:8000` (Java 서버는 `:8080`) |
| 같은 와이파이의 실제 기기 | `http://192.168.0.10:8000` |
| 외부 공개 | `https://farm.example.com` |

`192.168.0.10:8000` 처럼 스킴을 빼고 입력해도 자동 보정합니다.
내부망 http 통신을 위해 `Info.plist` 에 `NSAllowsLocalNetworking` 을 켜 두었고,
실제 기기에서 처음 연결할 때 iOS 의 로컬 네트워크 권한 알림이 한 번 뜹니다.

## 테스트

```bash
cd ios
swift test          # 맥(또는 Swift 툴체인이 있는 리눅스)에서 SmartFarmKit 테스트
```

* **응답 파싱** — 실제 서버 응답을 저장한 `dashboard.json` / `readings.json` 로 모델 매핑 검증
  (사업장 이름, 센서 8개, 자동제어 7건, 일정제어 19건, 조건 문자열 `감우 = 비안옴 | 온도1 > 30` 등)
* **요청 경로** — `URLProtocol` 스텁으로 `GET /api/dashboard?username=…`,
  `POST /api/devices/4/toggle?actor=…`, `PATCH /api/automations/1/enabled` 의 메서드·경로·본문 확인
* **오류 처리** — 400 응답의 `detail` 메시지 전달, 연결 실패 메시지, 잘못된 서버 주소
* **표기 규칙** — UTC → Asia/Seoul 변환, 센서 값·추세 기호, 서버 주소 보정, 설정 저장/상한

## 검증 상태

| 항목 | 상태 |
| --- | --- |
| 서버 응답 ↔ 모델 키 일치 | 실제 응답 JSON 과 모델 프로퍼티를 자동 대조해 **불일치 없음** 확인 |
| SmartFarmKit 컴파일·테스트 | Swift 6.0.3(리눅스)에서 `swift test` 19건 통과 |
| AppModel (폴링·제어·설정) | 리눅스에서 컴파일해 실제 Python 서버에 연결, 조회·제어·오류·연결 끊김 동작 확인 |
| SwiftUI 화면 | 리눅스에 SwiftUI 가 없어 API 스텁으로 타입 검사만 통과. **실제 SDK 빌드는 미검증** |
| SmartFarm.xcodeproj | `xcodeproj` 라이브러리로 생성·재확인(소스 13개, 중복·누락 없음). **Xcode 에서 여는 것은 미검증** |

## 서버 준비

```bash
# Python 버전 (저장소 루트)
python -m app.cli initdb && python -m app.cli seed --hours 24
SMARTFARM_HOST=0.0.0.0 python -m app.cli serve     # 8000 포트

# 또는 Java 버전
cd java && mvn package && java -jar target/smartfarm.jar   # 8080 포트
```

실제 기기에서 접속하려면 서버가 `0.0.0.0` 으로 바인딩되어 있고 맥/PC 방화벽에서 해당 포트가 열려 있어야 합니다.

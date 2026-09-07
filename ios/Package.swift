// swift-tools-version: 5.10
import PackageDescription

// 앱의 통신·모델·표기 계층(SmartFarmKit)만 따로 빌드·테스트하기 위한 패키지.
// 같은 소스가 iOS 앱 타깃에도 포함된다(ios/project.yml 참고).
let package = Package(
    name: "SmartFarmKit",
    platforms: [
        .iOS(.v17),
        .macOS(.v13),
    ],
    products: [
        .library(name: "SmartFarmKit", targets: ["SmartFarmKit"])
    ],
    targets: [
        .target(
            name: "SmartFarmKit",
            path: "SmartFarmKit"
        ),
        .testTarget(
            name: "SmartFarmKitTests",
            dependencies: ["SmartFarmKit"],
            path: "Tests/SmartFarmKitTests",
            resources: [.process("Fixtures")]
        ),
    ]
)

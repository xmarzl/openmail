// swift-tools-version:5.9
import PackageDescription

// Protokoll-Kern der iOS-App. Nur Foundation, keine fremden Pakete.
let package = Package(
    name: "OpenMailKern",
    platforms: [.iOS(.v17), .macOS(.v14)],
    products: [
        .library(name: "OpenMailKern", targets: ["OpenMailKern"]),
        .library(name: "OpenMailDemo", targets: ["OpenMailDemo"]),
    ],
    targets: [
        .target(name: "OpenMailKern"),
        // Schein-Server mit Testdaten (example.test) für Demo-Modus, Bildschirmfotos und Tests. Kein Netz.
        .target(name: "OpenMailDemo", dependencies: ["OpenMailKern"]),
        .testTarget(name: "OpenMailKernTests", dependencies: ["OpenMailKern", "OpenMailDemo"]),
    ]
)

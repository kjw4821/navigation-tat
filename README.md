# TAT Mobile Viewer (VG-05H) · v0.2 experimental

USB-C OTG SD카드 리더기를 휴대폰에 연결하여 TAT 영상 후보를 읽고 H.264 영상 재생을 시도하는 Android 네이티브 프로토타입입니다. VUGERA의 공식 앱이 아니며 PC 설치 파일이나 Windows DLL을 포함하지 않습니다.

## 범위
- USB Mass Storage Bulk-Only Transport (SCSI transparent, LUN 0) 감지, 선택 및 권한 요청
- 카드 용량 확인과 읽기 전용 RAW 영역 탐색 (READ CAPACITY(10), READ(10)만)
- TATLib 2.0.7 설치 파일에 동봉된 라이브러리의 정적 분석에 기반한 영상 후보 탐색
- 선택한 후보에서 Annex B 또는 4-byte length-prefixed H.264 접근 단위 추출
- 휴대폰 앱 내부 캐시의 임시 MP4로 변환하여 재생 (1280×720, 30fps 가정, 무음)
- Android 시스템 파일 선택기를 이용한 기존 MP4 등 영상 재생
- 탐색/변환 중단 및 USB 리더기 연결 해제 처리
- 일반 USB 점유 실패 시 확인 후 직접 접근 재시도: Android에 보고된 사용 중인 이동식 저장공간이 없는 경우에만 허용

## 중요한 제한
실제 VG-05H SD카드 샘플을 제공받지 못했습니다. 따라서 실제 TAT 카드 인식 및 영상 재생은 검증되지 않았고 일부 카드에선 영상 후보가 없거나 변환에 실패할 수 있습니다.
프로토타입은 TAT의 전체 인덱스, 영상 날짜, 순서, 정확한 FPS, 음성, 순환 덮어쓰기 이력을 구현하지 않았습니다. 물리적 위치 기준으로 보여주는 후보는 실제 정상·최신 녹화 목록과 일치하지 않을 수 있습니다. 손상된 패킷이나 비연속 영상은 건너뛰거나 후보만 표시할 수 있습니다.
Android가 USB 저장장치를 마운트하고 인터페이스를 점유한 경우 연결에 실패할 수 있습니다. v0.2는 일반 연결에 실패한 경우에만 사용자가 확인한 뒤 직접 접근을 시도합니다. Android에 보고된 활성 이동식 볼륨이 있다면 차단하지만, 장치별 드라이버의 실제 상태 및 다른 작업의 안전까지 보장하지는 않습니다. 직접 접근은 기존 USB 드라이버를 분리할 수 있으므로 원본 대신 백업한 테스트용 카드를 사용하세요. UASP, 다른 SCSI subclass, LUN 0 이외의 슬롯은 지원하지 않습니다.

**GitHub Actions에서 실험용 APK를 빌드할 수 있습니다.** 실제 기기에서 USB 및 영상 재생 검증은 아직 완료하지 못했습니다.

## PC에서 APK 생성 (Windows / Android Studio)
1. ZIP을 풀고 Android Studio에서 이 폴더( settings.gradle이 있는 폴더 )를 Open 합니다.
2. Android SDK Platform 35 및 Build Tools 35.0.0을 설치합니다. JDK 17 이상을 Gradle JDK로 사용합니다.
3. Android Studio가 Gradle wrapper를 생성하겠다고 제안하면 Gradle 8.9를 지정합니다. 제안하지 않으면 Gradle 8.9 설치 후 아래를 실행하여 wrapper를 생성하세요.
   ```powershell
   gradle wrapper --gradle-version 8.9
   .\gradlew.bat :app:assembleDebug
   ```
4. Android Studio에서 Build → Generate App Bundles or APKs → Generate APKs를 사용해도 됩니다.
5. 생성 위치: `app/build/outputs/apk/debug/app-debug.apk`. 휴대폰으로 복사하여 설치합니다.
6. 자동 설치가 차단되면 일반 Android 안내에 따라 신뢰하는 본인이 빌드한 APK인지 확인하세요.

### GitHub Actions로 빌드 (PC에 Android Studio가 없어도 가능)
새 저장소에 이 프로젝트의 전체 파일(숨김 .github 폴더 포함)을 올립니다. Actions 탭의 Build debug APK 워크플로를 실행하고 완료된 실행의 Artifacts에서 TAT-Mobile-Viewer-debug ZIP을 내려받으면 됩니다. 워크플로는 Android SDK 플랫폼 35, Gradle 8.9, JDK 17을 사용합니다. 빌드 결과는 Actions에서 확인할 수 있습니다.

## 실행 및 테스트
1. 원본 증거 SD카드를 백업하고 가능하면 복제본으로 테스트합니다.
2. 휴대폰에 앱 설치 후 OTG 카드 리더를 연결합니다. Android가 포맷을 권유하면 취소합니다.
3. 리더기 연결 → 해당 USB 장치 선택 → 권한 허용 → 카드 용량 표시 확인.
4. 일반 점유에 실패하면 내 파일에서 마운트 해제 후 재시도합니다. 안전 상태 확인 창이 나타나는 경우 백업한 테스트용 카드에만 직접 연결을 시도하세요. 연결이 끝나면 앱의 리더기 연결 해제 버튼을 누릅니다.
5. 영상 탐색을 누릅니다. 카드를 전체 탐색할 수 있어 시간이 걸릴 수 있습니다. 도중 중단 가능.
6. 영상 후보를 선택하면 앱 내부 캐시에 임시 MP4를 생성한 뒤 영상 재생을 시도합니다.
7. 재생이 안 되거나 영상 후보가 없는 경우에도 카드 포맷/설정 변경을 하지 않습니다.
8. 기본 영상 열기로 일반 MP4가 재생되는지도 확인하면 USB 및 TAT 문제와 구분할 수 있습니다.

앱 내부 캐시 이외의 쓰기 기능은 없습니다. 그런데 Android 자체의 USB 볼륨 관리가 카드에 변경을 가하지 않는다고 보장할 수는 없습니다. 중요 증거 데이터는 하드웨어 쓰기 방지 복제나 백업으로 보호하십시오.

## 정적 추론 구조 (확인 필요한 항목)
- TATLib.dll의 TAT_T_Read 루틴에 48바이트 영상 헤더와 20바이트 패킷 헤더가 관찰됨.
- 헤더 첫 DWORD 마스크 검사: 0xA5A5A500. 구현은 오탐을 줄이려고 상위 세 바이트를 정확히 A5 A5 A5로 제한함.
- 영상 헤더 오프셋 0x28에서 읽은 32-bit LE 길이로 패킷 데이터 영역을 제한함.
- 패킷 시작 DWORD LE 0xDCDCDCDC, payload size 오프셋 8, 데이터 시작 오프셋 20.
- 원본 코드의 1 MiB payload 제한 및 512바이트 디스크 섹터 단위 읽기에 맞춤.
- 100 MiB 최대 후보 크기 및 연속 2개 프레임 검증은 오탐 감소를 위한 프로토타입 정책.
- 일부 실제 카드에는 다른 구조·헤더 값·길이 해석이 있을 수 있음. 샘플 기반 교차 비교 필수.

## 검증
`bash tests/run.sh`로 메모리상의 모의 SD카드 이미지를 이용해 후보 3개, 잘못된 길이 및 헤더 거절, 패킷 경계, Annex B/AVCC 분리, 취소를 검증합니다. 이 테스트를 별도로 실행해 통과했습니다.
USB 강제 점유 조건(명시적 확인, 이동식 볼륨 상태, 취소)도 단위 테스트에서 검증합니다. 실제 Android USB 통신·MP4 muxing·실기 실행/설치 테스트는 수행하지 않았습니다.

GitHub Actions 빌드마다 디버그 키가 달라질 수 있습니다. 업데이트 설치가 서명 충돌로 실패하면 기존 테스트 앱을 삭제한 뒤 새 APK를 설치해야 합니다.

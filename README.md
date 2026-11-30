# ExamSignalDetector (시험장 전자기기 감지기 - 안드로이드 Kotlin)

남는 안드로이드 폰이나 미니 태블릿에서 **ESP32 없이 단독으로** 주변 BLE 기기(스마트폰·스마트워치·무선 이어폰)와 Wi-Fi 공유기·모바일 핫스팟을 감지하는 시험장 보조 감독 앱입니다.

- **완전 오프라인·무저장**: `INTERNET` 권한이 없으며, 수집된 신호와 MAC 주소는 메모리에서만 처리되고 저장·전송되지 않습니다.
- **무음 감독 지원**: 소리 없이 진동과 화면 색상으로만 경고합니다.

---

## 1. Android Studio 없이 APK 바로 받기 (GitHub Actions 자동 빌드)

PC에 Android Studio를 설치하지 않고 GitHub 무료 계정만으로 `.apk` 파일을 만들 수 있습니다.

1. **GitHub 새 저장소 만들기**
   - [github.com](https://github.com)에 로그인 후 우측 상단 `+ → New repository`를 클릭합니다.
   - Repository name에 `ExamSignalDetector` 입력, 공개 여부(Public 또는 Private 모두 가능) 선택 후 **Create repository**를 누릅니다.
2. **프로젝트 파일 올리기 (웹에서 드래그 앤 드롭)**
   - 압축을 푼 `ExamSignalDetector` 폴더 **안의 모든 파일과 폴더**(`.github`, `app`, `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `README.md`)를 업로드합니다.
   - *주의*: 웹 업로드 화면에서 숨김 폴더(`.github`)가 안 보이면 탐색기에서 **숨긴 항목 표시**를 켠 뒤 함께 올리거나, GitHub 웹에서 `Add file → Create new file`로 `.github/workflows/build-apk.yml` 파일을 직접 만들어 내용을 붙여넣으세요.
   - Git을 쓰시는 경우 아래 명령어로 한 번에 올릴 수 있습니다:
     ```bash
     cd ExamSignalDetector
     git init
     git branch -M main
     git add .
     git commit -m "Initial commit"
     git remote add origin https://github.com/<본인아이디>/ExamSignalDetector.git
     git push -u origin main
     ```
3. **자동 빌드 확인 및 APK 다운로드**
   - 저장소 상단 **Actions** 탭을 클릭합니다.
   - `Build Debug APK` 워크플로가 자동으로 실행됩니다(실행이 안 보이면 왼쪽 `Build Debug APK` 선택 → 우측 **Run workflow** 클릭).
   - 3~5분 뒤 초록색 체크 표시가 뜨면 해당 실행을 클릭하고, 하단 **Artifacts** 영역의 **`ExamSignalDetector-debug-apk`**를 눌러 다운로드합니다.
   - 내려받은 압축 파일 안의 `app-debug.apk`를 안드로이드 태블릿으로 옮겨 설치합니다(설치 시 '출처를 알 수 없는 앱 허용' 필요).

---

## 2. PC에서 Android Studio로 직접 빌드하기

1. Android Studio에서 **File → Open**으로 `ExamSignalDetector` 폴더를 엽니다.
2. Gradle 동기화가 끝난 뒤 상단 메뉴에서 **Build → Build Bundle(s) / APK(s) → Build APK(s)**를 클릭하거나, USB 디버깅을 켠 실기기에 **Run (▶)**으로 바로 설치합니다.

---

## 3. 시험 전 태블릿 사전 설정 (중요)

1. **Wi-Fi 스캔 제한 해제 (Android 10 이상 권장)**
   - `설정 → 휴대전화(태블릿) 정보 → 소프트웨어 정보 → 빌드 번호`를 7번 연속 탭해 개발자 옵션을 켭니다.
   - `설정 → 개발자 옵션 → 네트워크 → Wi-Fi 스캔 제한(Wi-Fi scan throttling)`을 **꺼짐(OFF)**으로 변경합니다.
2. **블루투스 및 위치 서비스(GPS) 켜기**
   - Android 정책상 Wi-Fi 스캔(`WifiManager`)을 위해 기기의 위치 서비스가 켜져 있어야 합니다.
3. **배터리 최적화 제외**
   - `설정 → 애플리케이션 → 시험장 신호 감지기 → 배터리 → 제한 없음`으로 설정합니다.

## 4. 시험장 사용 순서

1. 시험 시작 전 **스캔 시작**을 누르고 10~15초 기다립니다.
2. **기준선 등록** 버튼을 눌러 교실 공유기·전자칠판·감독관 기기 등 기존 신호를 무시 목록에 넣습니다.
3. **RSSI 임계값 슬라이더**를 교실 크기에 맞게 조절합니다(기본값 `-65 dBm`, 옆 반 신호가 잡히면 `-60 dBm` 쪽으로 높임).
4. 시험 중 임계값보다 강한 새 기기가 감지되면 진동과 빨간 경고 배지로 표시됩니다.

# WorldBackup (Paper 26.3 / 26.4)

서버 최상위 폴더에 `worldbackup` 폴더를 생성하고, 설정한 주기마다 모든 월드를 하나의 `.zip` 파일로 자동 백업하며 오래된 백업을 자동 삭제하는 Paper 플러그인입니다.

## 주요 기능
- 서버에 로드된 모든 월드(`world`, `world_nether`, `world_the_end` 등)를 하나의 `.zip` 파일로 압축
- 백업 시작/완료/오류 및 오래된 백업 삭제 시 **콘솔 + 플레이어 채팅창** 동시 알림
- 비동기 압축 처리로 서버 멈춤 최소화 & `session.lock` 자동 제외로 파일 잠금 오류 방지
- `config.yml`에서 백업 주기(`interval-minutes`)와 보관 기간(`retention-hours`) 자유롭게 설정

## 빌드 방법

### 방법 1: IntelliJ IDEA로 빌드
1. 압축을 푼 `WorldBackup` 폴더를 IntelliJ IDEA로 엽니다.
2. Gradle 동기화가 끝나면 우측 **Gradle** 탭 → `Tasks` → `build` → `build` 더블클릭.
3. `build/libs/WorldBackup-1.0.0.jar` 파일을 서버의 `plugins` 폴더에 넣으면 끝!

### 방법 2: GitHub Actions로 자동 빌드 (PC에 JDK 설치 없이)
1. 새 GitHub 저장소를 만들고 압축 푼 파일들을 전부 업로드합니다 (`.github/workflows/build.yml` 포함).
2. GitHub 저장소 상단의 **Actions** 탭 → 워크플로우 실행 완료 후 하단의 `WorldBackup-JAR` 아티팩트를 다운로드합니다.

## 명령어 (OP 권한)
- `/wb now` : 즉시 수동 백업 실행
- `/wb reload` : `config.yml` 설정 리로드
- `/wb status` : 현재 백업 주기, 보관 기간, 저장된 백업 개수 및 총 용량 확인

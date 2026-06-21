# REPORT — 금·은 시세 (MetalNow) v1.1

- 회사: F (TickerLab / MarketData)
- 작업일: 2026-06-21
- 범위: 순수 UI/레이아웃/색/타이포 정교화 (데이터·환산 로직 무변경)
- versionCode 1 → 2, versionName "1.0" → "1.1"

## 작업 목표 (CEO 지정: UI 다듬기)
기능/데이터 로직(fetchAll, throttle 60초 2회, 5분 자동갱신, 캐시, gold-api/open.er-api 무키, 단위 환산)은 전혀 건드리지 않음. UI만 정돈.

## 변경 내용

### 1. 다크 테마 팔레트 정리 (ui/Theme.kt)
- Brand에 의미 기반 색 토큰 추가: GoldSoft, SurfaceHi, Divider, Up(상승 빨강), Down(하락 파랑), Flat(보합), Live(초록), Saved(앰버).
- 배경/표면을 살짝 더 깊게(0xFF101218 / 0xFF1B1E26) 조정해 카드 대비 향상.
- darkColorScheme에 outline = Brand.Divider 추가 → 구분선·테두리 일관 적용.
- 카드/배지 색이 매직넘버 대신 토큰을 참조하도록 통일.

### 2. 금속 행 카드 재정돈 (MainActivity.kt MetalCard)
- 라운드 16→18dp, 패딩을 가로/세로 분리(16/14)로 균형 조정.
- 금속 아이콘 원형 배지에 액센트 링(border) 추가 → 금/은/백금/팔라듐 일관된 원형 배지.
- 가격(메인) 25sp ExtraBold + 음수 letterSpacing으로 강조, 보조정보(1g/1oz)는 차분한 onSurfaceVariant로 계층화.
- 메인값과 보조요약 사이에 HorizontalDivider(outline 60% alpha) 삽입해 시선 분리.
- 등락률을 칩 배지(반투명 배경 + ▲▼ 색)로 감싸 가독성 향상.

### 3. 타이포·단위 토글 (MainActivity.kt)
- 단위 선택을 개별 박스 3개 → 하나의 컨테이너 안 세그먼트 토글로 통합(선택 시 골드 채움, 비선택은 투명).
- 헤더 타이틀 23sp + 음수 letterSpacing, 새로고침을 골드 pill 버튼으로 교체.

### 4. 상단 상태 표시 (StatusBar 신규 Composable)
- 실시간 / 저장값 상태를 색 도트 + 라벨이 든 상태 배지로 표시.
- 마지막 갱신 시각·환율 병기, 로딩 중에는 갱신 중… 텍스트 인디케이터(헤더 스피너와 함께).
- throttle 안내 토스트는 그대로 유지(로직 무변경).

## 컴파일 함정 점검
- 문자열 템플릿 한글 흡수 이슈: 모든 템플릿을 ${...} 중괄호로 점검 완료(${gram}원, ${fmtKrw(usdKrw)}원 등).
- self-check grep 패턴 결과 없음(통과).
- 신규 사용 API: HorizontalDivider(material3.* 와일드카드 import 포함), Color.Transparent, letterSpacing(Text 파라미터) — import 추가 불필요.
- 괄호/중괄호 짝, import 확인 완료.

## 검증 한계
- 샌드박스 빌드 불가(SDK 없음) → 구문/템플릿 정적 점검으로 검증함.
- assembleDebug 실기기 확인 필요 (Android Studio에서 빌드·실행 확인 요망).

## 미수정(지시대로 제외)
- 대시보드 파일(catalog.js, data.js, 앱미리보기.html, _앱_관리목록.md) 무변경.
- 데이터/네트워크/환산 로직 무변경.

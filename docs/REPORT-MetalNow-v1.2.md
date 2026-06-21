# REPORT — 금·은 시세 (MetalNow / TickerLab Company F) v1.2

- 경로: F:\AndroidStudioProjects\MarketData\MetalNow / com.ryu.metalnow
- 작업: CEO 요청 "올랐는지 내렸는지" → **전일 종가 대비 등락(주식 방식)** 표시
- 버전: versionCode 3, versionName "1.2" (출시 전이라 버전 유지, 내용만 전일종가 방식으로 확정)

## 배경 / 설계 결정
gold-api 무료·무키는 현재가(price)만 제공, 전일 종가/등락 필드 없음. CEO 판단으로 주식과 동일하게 "전일 종가 대비"로 결정(오늘 시가 대비 방식은 폐기).

## 구현 (무키 유지)
- SharedPreferences에 심볼별 `prev_<sym>`(전일 종가 기준)·`last_<sym>`(오늘 마지막 받은 시세)·`obsDate`(관측 날짜) 저장.
- 갱신 로직:
  - 최초 실행: 비교 대상 없음 → prev=현재가(0%).
  - 날짜 변경 감지(obsDate≠오늘): 직전일 `last_<sym>`(어제 마지막 시세)를 전일 종가 `prev_<sym>`로 승격.
  - 같은 날: prev 유지, last만 현재가로 갱신.
- 카드 등락 = 현재 USD/oz ÷ prev − 1. 환율 영향 제외(순수 국제 금속가).
- 배지: "오늘 ▲ 0.82%" 형태. 시작 시 prev 로드해 캐시 시세에도 즉시 표시.
- InfoDialog 안내: "전일 종가 대비·공식 종가 아닌 직전 거래일 마지막 수신 시세 기준·환율 영향 제외" 명시.
- 데이터 수집/throttle/캐시/환산 로직 불변.

## 동작 흐름
- 월요일 첫 실행: (최초라면 0%) 이후엔 직전 거래일 마지막 시세 대비로 갭 포함 등락 표시.
- 화요일: 월요일 마지막 시세가 전일 종가가 되어 그 대비로 표시.
- 주말/휴장: 국제가 정지 → 등락도 정지(정상).

## 한계
"공식 전일 종가"가 아니라 "앱이 직전 거래일 마지막으로 받아둔 시세" 기준. 며칠 만에 켜면 마지막 사용일 기준이 됨. 금은 24시간 거래라 공식 종가 개념이 약함.

## 검증
한글 흡수 문자열 grep 0건. dayKey용 import(SimpleDateFormat/Date/Locale) 기존 존재. ⚠️ 샌드박스 빌드 불가 → Android Studio assembleDebug + 실기기(평일 장중·날짜 경계) 확인 필요.

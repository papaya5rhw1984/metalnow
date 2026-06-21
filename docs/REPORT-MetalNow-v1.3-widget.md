# REPORT — 금·은 시세 (MetalNow / TickerLab Company F) v1.3 — 홈 화면 위젯

- 경로: F:\AndroidStudioProjects\MarketData\MetalNow / com.ryu.metalnow
- 작업: CEO 요청 "금시세 한 줄 위젯, 전일 대비 현재 시세까지"
- 버전: versionCode 4, versionName "1.3"

## 추가 파일
- `res/layout/widget_metal.xml` — 한 줄 레이아웃(🥇 금 / 가격 / 등락). RemoteViews 호환(LinearLayout+TextView)
- `res/drawable/widget_bg.xml` — 라운드 다크 배경
- `res/xml/metal_widget_info.xml` — appwidget-provider(minWidth 180dp·높이 40dp·updatePeriodMillis 30분·resize 가로·previewLayout)
- `java/com/ryu/metalnow/MetalWidgetProvider.kt` — AppWidgetProvider
- `res/values/strings.xml` — widget_desc 추가
- `AndroidManifest.xml` — <receiver> 등록(APPWIDGET_UPDATE + meta-data)

## 동작
- 표시: "🥇 금   498,300원/돈   ▲ 0.52%" (금 1돈 KRW + 전일 종가 대비 %, ▲빨강/▼파랑/≈회색)
- 데이터: 본체 앱과 동일 SharedPreferences("metalnow") 키(prev_XAU/last_XAU/obsDate/wKrw) 공유 → 앱·위젯이 같은 전일 종가 기준
- 갱신: 30분마다 시스템 자동 + 앱이 시세 받을 때 `MetalWidgetProvider.refreshAsync()`로 동기화. 위젯 자체 throttle 50초
- 네트워크: 무키(gold-api XAU + open.er-api KRW)만, 백그라운드 스레드(thread{})에서
- 탭: 위젯 클릭 → 앱 실행(getLaunchIntentForPackage + PendingIntent.FLAG_IMMUTABLE)
- 첫 추가 직후 데이터 없으면 "불러오는 중…" 표시 후 갱신

## 검증
- 한글 흡수 문자열 grep 0건. R.layout/R.id 참조 일치(w_root/w_price/w_change). INTERNET 권한 기존 존재
- ⚠️ 샌드박스 빌드 불가 → Android Studio assembleDebug + 실기기에서 위젯 추가/표시/탭/30분 갱신 확인 필요

## 한계
- updatePeriodMillis 최소 30분(안드로이드 제약). 더 잦은 갱신은 앱을 열거나 위젯 탭 후 복귀 시 동기화로 보완
- 전일 종가는 무키 한계상 "직전 거래일 마지막 수신 시세" 기준(앱과 동일)

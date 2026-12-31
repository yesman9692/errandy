# 기준 예시 파일(golden) 목록

옛 폰비서 앱(`phone-agent` 0.2.21) 코드에서 내부 명령마다 인자 JSON·결과 JSON의 꼴을 뽑은 것. 총 **244개**(핑퐁 `handoff` 12 + `status/ok_handoff_waiting` 1 + `tap/err_approval_denied_reason` 1 추가, 그 전 230, 추출 214 → M0이 설계서 갱신분 반영: plan 3개 빼고 4개 넣음, settings_* 12개 새로). P1(안전 코어가 이 꼴을 낸다)·P2(MCP 층이 이 꼴을 받아 포장한다)가 같은 파일로 시험한다. 꼴을 바꾸려면 계약 변경 절차(spec 7.3).

- ⭐ **규범 = 꼴**(명령·인자 이름, 결과 키·자료형, 오류 코드, 표식). `detail`·`message`·`hint`·`notice`의 **문장은 예시**이고 문구 주인은 P1. M0이 문장 속 옛 도구 이름(phone_read_screen·phone_open_app)과 "폰비서"·`"app":"phone-agent"`를 새 이름(phone_screen·phone_navigate action=open_app·Errandy·errandy)으로 바꿔 두었다. `detail`에는 폰 밖 글(화면·알림·앱 이름·받는 사람)을 넣지 않는다(계약 `CoreResult.Err`).
- 파일 꼴: `command`·`case`·`description`·`source`(옛 앱 기준 경로)·`args`·`result`.
- `result.kind`: `ok`(+`json`, 표식이면 `marker`, 스크린샷이면 `image{width,height}` — `data_b64`는 이미지로 빠짐) / `err`(+`code`·`detail`).
- 경우 이름 앞머리: `ok*` 정상, `err_*` 오류, `marker_*` 정상 결과 + 표식.
- `_common/`: 전역 관문 오류. 명령 이름은 대표로 `tap`(예외 1개: `err_unknown_command`는 정의상 모르는 이름 `not_a_command`). 직행 도구의 `rate_limited`는 `alarm_set/err_rate_limited`.

## 명령별 파일

| 명령 | 수 | 경우 |
|---|---|---|
| `_common` | 14 | `err_stopped_by_user`, `err_paused_by_user`, `err_approval_pending`, `err_busy`, `err_blocklist_unconfirmed`, `err_locked`, `err_internal_error`, `err_accessibility_off`, `err_denied_by_policy_no_probe`, `err_denied_by_policy_blocked_screen`, `err_denied_by_policy_protected_screen`, `err_denied_by_policy_bounced`, `err_denied_by_policy_rate_limited_screen`, `err_unknown_command` |
| `status` | 12 | `ok_handoff_waiting`, `ok_open`, `ok_claude_foreground`, `ok_stopped`, `ok_paused`, `ok_blocklist_unconfirmed`, `ok_blocked_app`, `ok_protected_screen`, `ok_notice_panel`, `ok_plan_active`, `ok_locked_accessibility_off`, `ok_bounced_blocked_app` |
| `read_screen` | 8 | `ok`, `marker_no_nodes`, `marker_hidden_screen`, `marker_claude_app_foreground`, `marker_claude_app_foreground_last_app`, `err_no_target_window`, `err_denied_by_policy_protected`, `err_denied_by_policy_system_ui` |
| `screenshot` | 7 | `ok`, `ok_cropped_split`, `marker_hidden_screen`, `marker_claude_app_foreground`, `err_screenshot_failed`, `err_denied_by_policy_k9_off`, `err_no_target_window` |
| `wait` | 7 | `ok_found`, `ok_gone`, `ok_timeout`, `marker_hidden_screen`, `marker_claude_app_foreground`, `err_bad_args_no_text`, `err_no_target_window` |
| `tap` | 20 | `ok_by_index`, `ok_by_text_exact`, `marker_ambiguous_selector`, `err_selector_not_found`, `err_stale_screen`, `err_approval_denied`, `err_approval_denied_reason`, `marker_no_nodes`, `ok_changed_false`, `ok_changed_unknown`, `ok_plan_used`, `ok_approved_individual`, `ok_bounced_blocked_app`, `err_bad_args_no_index`, `err_approval_timeout`, `err_target_changed`, `err_stale_after_approval`, `err_denied_by_policy_own_sensitive`, `err_action_failed_exception`, `err_action_failed` |
| `long_press` | 7 | `ok_by_index`, `ok_by_text_exact`, `marker_ambiguous_selector`, `err_selector_not_found`, `err_stale_screen`, `err_approval_denied`, `marker_no_nodes` |
| `gesture` | 10 | `ok_tap`, `ok_swipe`, `marker_no_nodes`, `ok_plan_used`, `err_bad_args_out_of_screen`, `err_bad_args_swipe_no_end`, `err_bad_args_kind`, `err_denied_by_policy`, `err_target_changed`, `err_action_failed` |
| `type` | 13 | `ok_by_index`, `ok_submit`, `ok_focused_node`, `ok_focused_via_ime`, `ok_xy`, `marker_no_nodes`, `err_bad_args_no_text`, `err_bad_args_no_target`, `err_bad_args_too_long`, `err_not_editable`, `err_no_input_focus`, `err_ime_unavailable`, `err_approval_denied_submit` |
| `scroll` | 8 | `ok_moved`, `ok_list_end`, `ok_moved_unknown`, `err_bad_args_direction`, `err_bad_args_no_horizontal`, `err_bad_args_not_scrollable`, `err_no_target_window`, `err_action_failed` |
| `global` | 5 | `ok_back`, `ok_home`, `err_bad_args`, `err_denied_by_policy_hidden`, `err_action_failed` |
| `open_app` | 10 | `ok_front`, `ok_side`, `ok_side_unavailable`, `ok_side_unavailable_screen`, `ok_last`, `marker_ambiguous`, `err_app_not_found`, `err_bad_args_place`, `err_bad_args_no_app`, `err_action_failed` |
| `finish` | 5 | `ok_returned`, `ok_split_closed_not_returned`, `ok_no_overlay`, `err_accessibility_off`, `err_action_failed` |
| `active_notifications` | 5 | `ok`, `ok_filtered`, `ok_empty`, `err_permission_missing`, `err_invalid_args_limit` |
| `notifications` | 4 | `ok`, `ok_filtered`, `ok_empty`, `err_bad_args_since` |
| `reply_notification` | 5 | `ok`, `err_notification_gone`, `err_approval_denied`, `err_approval_timeout`, `err_invalid_args_no_text` |
| `plan` | 16 | `ok_granted`, `ok_granted_money_call`, `ok_granted_send_any_k31_on`, `marker_plan_rejected_unknown_key`, `marker_plan_rejected_scope_empty`, `marker_plan_rejected_pay_limit`, `marker_plan_rejected_send_no_to`, `marker_plan_rejected_call_no_to`, `marker_plan_rejected_not_grantable`, `marker_plan_rejected_app_not_in_apps`, `marker_ambiguous`, `err_plan_cooldown`, `err_locked`, `err_app_not_found`, `err_approval_denied`, `err_approval_timeout` |
| `settings_get` | 2 | `ok`, `ok_customized` |
| `settings_request` | 10 | `ok_tighten_applied`, `ok_loosen_approved`, `ok_allow_app_approved`, `err_setting_not_requestable`, `err_approval_denied`, `err_approval_timeout`, `err_settings_cooldown`, `err_busy`, `err_locked`, `err_invalid_args_too_many` |
| `alarm_set` | 7 | `ok`, `ok_with_label_days`, `err_invalid_args_hour`, `err_invalid_args_weekday`, `err_rate_limited`, `err_clock_app_missing`, `err_approval_denied` |
| `alarm_dismiss` | 6 | `ok_by_label`, `ok_by_time`, `err_invalid_args_both`, `err_invalid_args_none`, `err_approval_denied`, `err_approval_timeout` |
| `timer_set` | 3 | `ok`, `err_invalid_args_seconds`, `err_clock_app_missing` |
| `calendar_list` | 5 | `ok`, `ok_truncated`, `err_range_too_long`, `err_invalid_args_order`, `err_permission_missing` |
| `calendar_add` | 5 | `ok`, `ok_all_day`, `err_invalid_args_no_title`, `err_no_writable_calendar`, `err_permission_missing` |
| `contacts_search` | 5 | `ok`, `ok_empty`, `err_invalid_args_short`, `err_rate_limited_daily`, `err_permission_missing` |
| `media` | 6 | `ok_control`, `ok_now_playing`, `ok_now_playing_none`, `err_no_media_session`, `err_invalid_args_action`, `err_permission_missing` |
| `volume` | 5 | `ok_get_all`, `ok_set`, `err_invalid_args_level_percent`, `err_invalid_args_level_max`, `err_volume_blocked` |
| `flashlight` | 5 | `ok_on`, `ok_off`, `err_camera_in_use`, `err_tool_failed_no_flash`, `err_invalid_args` |
| `dnd` | 4 | `ok_status`, `ok_on`, `err_permission_missing`, `err_invalid_args_mode` |
| `intent` | 9 | `ok`, `err_intent_not_allowed`, `err_extras_rejected`, `err_data_not_allowed`, `err_app_not_found`, `err_ambiguous_target`, `err_locked`, `err_invalid_args_unknown_key`, `err_approval_denied` |
| `intent_list` | 3 | `ok`, `ok_empty`, `err_invalid_args` |
| `handoff` | 12 | `ok_started_waiting`, `ok_waiting`, `ok_done_user`, `ok_done_user_home`, `ok_done_unlock`, `ok_none`, `err_handoff_pending`, `err_handoff_cancelled`, `err_handoff_timeout`, `err_handoff_cooldown`, `err_bad_args_reason`, `err_bad_args_ask` |

## 표식 경우(정상 결과 + 표식)

| 표식 | 명령 | 결과 안 키 | MCP 층 처리(옛 bridge) |
|---|---|---|---|
| `plan_rejected` | plan | `plan_rejected`·`key`·`reason` | 오류 `plan_rejected`로 바꿈 |
| `ambiguous` | open_app, plan | `ambiguous`·`candidates[{app,package}]`(최대 8)·`message` | 오류 `app_ambiguous`로 바꿈 |
| `ambiguous_selector` | tap, long_press | `ambiguous_selector`·`done:false`·`candidates[{index,kind,text,hint}]`(최대 8) | 오류 `ambiguous_selector`로 바꿈(후보는 외부 글 머리말) |
| `hidden_screen` | read_screen, screenshot, wait | `hidden_screen: true`와 `reason`, 까닭이 막힌 앱이면 그 이름 `blocked_apps` | 글 안내(오류 아님). 조작 명령은 표식이 아니라 `denied_by_policy` 오류 |
| `claude_app_foreground` | read_screen, screenshot, wait | `claude_app_foreground`·`message`, 직전 앱이 있으면 `last_app_available`·`hint` | 글 안내 |
| `no_nodes` | read_screen / tap·long_press·gesture·type | 읽기: `node_count:0`·`screen:""`·`hint` / 조작: `changed:null`·`no_nodes:true` | 안내 덧붙임 |

표식은 아니지만 결과에 덧붙는 키: `approval`(`individual`·`plan` — 어떻게 승인됐는지 낱말만, 승인 없으면 키 없음, Dispatcher — `tap/ok_approved_individual`), `plan_used`(작업 승인으로 나간 동작, Dispatcher — `tap/ok_plan_used`·`gesture/ok_plan_used`), `bounced_blocked_app`(화면 도구 결과·status — `tap/ok_bounced_blocked_app`), open_app 결과 `{app, requested, placement, side_verified, note?, reason?}`(실기 보완 9: `note:"side_unavailable"` + `reason`은 `screen_not_splittable`·`split_not_verified`), `via:"ime"`(type).

## 추정 항목

- `notifications/*` 전부가 새 명령(옛 앱에 없음). 결과 꼴은 옛 bridge `notifications.py`·`daemon.py _op_notifications` 그대로, 인자 `since`는 설계서 4.2.1대로 epoch 밀리초(옛 bridge는 ISO).
- `notifications/ok_filtered` — description에 [추정] 표시
- `notifications/err_bad_args_since` — description에 [추정] 표시

## 옮길 때 주의(옛 꼴과 새 계약의 차이)

- **직행 도구·intent 계열의 오류**: 옛 앱은 `error` 한 문자열(`"invalid_args: hour must be in 0..23"`)로 보냈고 `detail` 필드는 없었다. 여기서는 `code`(`: ` 앞)·`detail`(뒤)로 나눴다(description에 옛 원문 표시). 일부 detail에는 입력값·예외 이름이 섞인다(고정 문장 아님 표시).
- **같은 뜻 다른 코드**: 화면 도구 인자 오류는 `bad_args`, 직행 도구는 `invalid_args`.
- **화면 도구의 check 거부 코드 뭉개짐**: 화면 도구는 `rate_limited`·`paused_by_user` 등 check()의 이유를 `denied_by_policy`로 바꿔 낸다(`ScreenRuntime.denyCode`). 직행 도구는 그대로 낸다.
- **사람 이름이 든 고정 문장**: `ErrorDetails.PROTECTED_SCREEN`·`SYSTEM_UI_COVERING`, `OwnUi.SENSITIVE_REASON` 원문에 사람 이름이 있어 여기서는 '사용자'로 바꿨다. P1이 원문을 고쳐야 이 파일과 맞는다.
- **plan**(M0 갱신, 설계서 V-FR-030·054·3.11): `send.to` 필수 — 기본은 `marker_plan_rejected_send_no_to`(reason `to_required`, M0 제안 이름), K31 켬일 때만 `ok_granted_send_any_k31_on`. 돈·설치·통화 범위 추가(`ok_granted_money_call`, `call.to` 필수). 창구 없음(`no_channel`)·`plan_disabled`(K27 끔)는 새 판에 없어 뺐다(창구 = 주체, 계획 미리 승인은 절대 바닥).
- **settings_get·settings_request**(새 명령, 설계서 3.11·3.12): 옛 코드가 없어 **꼴 전체가 M0 제안**이다(값은 모두 글자, allow_apps·deny_apps만 앱 이름 배열, 결과 `approval`=none|biometric·`applied[{key,from,to}]`·`plan_ended`). P1·P2가 다르게 하고 싶으면 계약 변경 절차.
- **옛 도구 이름이 박힌 고정 문장 — 정리됨(실기 보완 10, 2026-12-18)**: message·hint·detail 속 도구 이름은 공개 도구(`phone_navigate action=open_app`·`phone_screen`·`phone_tap`+`phone_type target=focused`)이고 `contracts` `ToolHints` 상수가 단일 출처다. 시험(`GoldenTest.toolNamesInClaudeVisibleTextArePublic`)이 확인한다.
- **오류 코드 상수 위치**: 옛 `policy/ErrorCodes.kt`에는 17개뿐(그중 `hidden_screen`·`plan_rejected`는 표식 전용). 화면 도구 `ErrorCode`·`IntentErrors`·직행 도구 문자열에 나머지가 흩어져 있다 — 전수 목록은 M0 보고 참고.
- **status**: `app:"phone-agent"`는 옛 이름. `version`·`model` 등은 예시 값.

## alpha.6 추가(2026-12-20)

기준 예시 5개를 더했다: `capture/ok`·`capture/err_capture_blocked`·`capture/err_hidden_screen`, `handoff/ok_done_auto`·`handoff/ok_done_answer`·`handoff/err_bad_args_confirm_ask`(위 표의 `handoff` 12개는 alpha.6 전 값 - 지금 `handoff`는 15개, `capture`는 3개). 총 **250개**.

## 시작 승인 개편 M0(2026-12-22)

승인 유예를 없애(SA-FR-60) `tap/ok_approved_grace`를 지우고(`tap` 21→20, 총 **249개**), 설정 예시의 유예 손잡이를 K1·K27·K28로 바꾸고, 상태·설정 조회의 손잡이 목록에서 뺐다.

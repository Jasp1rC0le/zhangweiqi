# Campthink · Daily entry and control continuity

Scope: existing Vue chat home, composer surround, shared selection indicator, sidebar icon geometry. Preserve the dark introduction, voice hold/release flow and teaching permissions. Use MotionSites' restrained light, explicit layering and screenshot iteration; no new media or fonts.

The home row contains four real destinations: 我的课表 → /timetable, 考勤请假 → /zhongde-attendance, 校园墙 → /wall, 食堂评分 → /canteens. Existing role resolution remains on the attendance page. Route changes save the current draft; none sends a chat message. Campus information remains accessible from tools and questions.

Four equal columns, maximum 440px, 12px gaps (8px below 760px), at least 88px touch targets. Use the existing system font, a 22px/1.35 heading (20px on mobile), 14px/1.4 labels (13px at 360px and below). Icon badges are 48px including padding, 16px radius, 26px line icons. Rose #b13d64 / #fbe3eb for timetable; teal #187765 / #ddf1e9 for attendance; violet #7950b1 / #eee5fa for wall; amber #996013 / #f9eacc for food. Only badges carry these colours; labels remain #263447. A white upper sheen, 1px inset highlight and a low-opacity contact shadow give depth without enlarging hit targets on press.

Sidebar badges return to 36px border-box including 7px padding, 11px corners; rows retain their current accessible touch area. Content-box padding must never inflate their rendered size. Active label, badge and moving background must align without overlaps.

The chat canvas and composer surround share --page-paper. Only the input itself uses the raised white surface: 22px corners, page-line border, soft 0 8px 24px -14px shadow. No full-width white band. Keep one bottom dock, measured textarea growth, visual viewport keyboard handling and safe areas. Do not add fake content to fill conversation space.

Selection groups create an isolated paint context. The decorative marker stays at z-index -1, controls at 1. Use two-dimensional translate for the marker to avoid an unnecessary mobile compositing layer. Existing 340ms cubic-bezier(.22,.8,.24,1) movement remains; labels are never animated to opacity zero. Reduced motion disables movement. The marker never captures pointers, focus or business state. Both declarative and installed markers use the same layer order.

Verify before/after desktop and phone screenshots. Cover 320, 390 and 1440px, Chromium and WebKit, normal and reduced motion; exercise horizontal tab scrolling, rapid selection, keyboard focus and route return. Check actual painted selected labels, not just DOM presence. Check four destinations, draft preservation, no navigation reload, text/voice composer states, sidebar badge bounds, no horizontal page overflow. Public verification must match every built resource before the deployed source enters the daily Git queue.

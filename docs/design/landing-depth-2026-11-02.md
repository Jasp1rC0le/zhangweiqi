# Campthink — a campus that unfolds

## Brief and decisions

Campthink serves students and staff at 天津中德应用技术大学. The public introduction must explain the real product in seconds: campus questions, research and code help, personal timetables, canteen ratings and the campus wall. Existing blue, Chinese typography, legal identity and the accepted sign-in interaction are constraints. This is an upgrade in the current Vue/Vite stack, not a standalone mockup, new subscription offer or invented product. The mood is bright, dimensional and precise. The signature is the actual Campthink mark built as a shallow blue sculpture, with physical side walls, a light receiving surface and two small functional vignettes. It is real CSS perspective geometry rather than a photograph of an interface. The public page receives the strongest expression; shared workspace controls inherit the same directional light at a much quieter level.

Study references: MotionSites 3D Collectible Hero for position/scale/depth hierarchy, and Email Landing Page for clear product anatomy and a consistent surface material. Borrow techniques only. No example brand, testimonials, prices, logos, video or unsupported numbers will ship. Source media is the existing proprietary CampMark path and current product components. No stock assets, generated bitmaps, external fonts, new libraries or 3D model downloads are needed. This keeps the signature available on phones, including when JavaScript animation is disabled.

## Type and colour

Keep the named site stack: SF Pro Display/SF Pro Text, Helvetica Neue, PingFang SC and sans-serif. It is an intentional installed system stack, with no network font dependency. Headline: 82px desktop, 66px at 1024px, 48px at 393px and 42px at 320px, weight 600, line-height 1.12, tracking -0.035em. Body: 18px desktop, 15px mobile, line-height 1.65, weight 400. Navigation and CTA: 14px/15px and weight 500; example labels 12–14px. The small decorative vignettes use 10–12px because they are imagery; all actual actions and important descriptions remain normal readable sizes.

Page paper #f5f8fe; surfaces #ffffff; ink #15263f; muted #5b6b80; accent #0b62db; accent hover #084db0; soft #eaf2ff; edge #dce6f4. Deep chapter #102044, foreground #f5f8ff, secondary #c0cee4. Use blue and neutrals for all lighting. Existing pink/lilac course illustrations may remain, but do not introduce a second saturated brand accent. A static radial light behind the object has blue opacity at most .09, falling to the page background by 70%; no full-screen animated blur or noise. Selection remains the site's blue. Existing logo, favicon and filings remain intact.

## First viewport

The header stays 88px tall at desktop, 72px mobile. Its container is at most 1280px with gutters 48px desktop, 28px tablet and 20px phone. The wordmark stays left and navigation has clear 44px targets; the login action remains right. Preserve the current mobile rule that hides secondary links rather than forcing a second line. Use a blue mark and a restrained white/blue raised login control; no new menu is necessary.

Hero grid is .92fr / 1.08fr with a 40–64px gap and a maximum width of 1280px. The desktop hero, including its padding, fits below the header in a 900px-tall viewport. Left reading order is headline, one short line, then primary and secondary actions. Exact copy: H1 “你的校园 / 在这里展开”; subline “查课表，聊学习，评食堂”; primary “开始使用”; secondary “向下探索”. Keep the existing login destination, mode selection and section navigation handlers. No automatic account creation, question submission or model requests.

The right stage is 600px high. Its untransformed wrapper receives pointer coordinates. The mark is 320px square and uses the exact two polygons of CampMark, each with separate side walls 24px deep. A front plane at translateZ(24px) is saturated blue with a light top edge; side walls use #084db0 and #063f99 according to their direction. The pose is rotateX(18deg), rotateY(-24deg), rotateZ(-10deg). Place it around the horizontal centre, in the upper 45% of the stage. A soft contact ellipse and a white shallow platform below it explain the light direction and scale. Keep all decorative geometry aria-hidden and provide one meaningful image description on the whole scene.

A small timetable vignette floats left of the mark, 164px wide, rotated -9deg in the image plane with a slight Y tilt. It contains a timetable icon, “我的课表”, three weekday labels and generic course-colour bars. A rating vignette floats right, 178px wide, with a bowl icon, “食堂评分” and “下一顿 / 听听同学怎么说”. Do not use real private course names, teacher names or rooms; do not invent a merchant rating, review count or public adoption statistic. The existing interactive question/answer example remains in front near the bottom, width 420px, with a 20px radius and a directional shadow. Its label continues to say “使用示例 · 非实时回答”. Controls stay level and readable; perspective is on the decorative layers, not the form targets.

## Remaining page

Keep the three real AI capabilities and their existing destinations. Shorten the section heading to “三种能力 / 一种顺手”. Use the existing unequal three-column layout at desktop, one column on phone. Preview surfaces gain an upper white highlight, a 20px radius and a shadow cast down/right; the chapter background becomes deep blue with one still light falloff. Each capability remains identified by its primary title and a 44px action. The old illustrative source labels and non-live note remain; no artificial results or testimonials are added.

The campus-life section keeps its existing illustrative scene and real links to canteen ratings and the campus wall. Heading becomes “每一节课 / 每一顿好饭”. Give its existing visual panels consistent shallow volume without moving the text into a tilted plane. The closing section repeats the blue sculpture/mark vocabulary with “你的校园 / 现在就展开” and a simple “开始使用” action. Footer, privacy link, contact address, operator and both filing links remain in normal document flow.

## Interaction and motion

The scene's pointer controller operates only with hover/fine pointer, active first chapter, visible document and no open login/contact dialog. Normalize against the stationary wrapper to [-.5,.5], clamp out-of-bounds input, and ease with lerp .12. Horizontal camera rotation is at most ±6deg; vertical is at most ±3.5deg. Stop requestAnimationFrame once the difference is below .0005; never run an idle render loop. Pointer leave eases to neutral, while reduced motion, route change or disposal cancels the frame and resets immediately. Touch keeps the same static 3D pose and normal vertical scrolling, with no orientation permission or gesture capture.

Use one introduction settle, 700ms cubic-bezier(.22,1,.36,1), from translateY(14px) and a slightly reduced scale to the visible final pose. Keep all content visible by default. Shared hover/press feedback is 150–220ms and uses changes to shadow or colour, not shifting form geometry. Existing login entry and success animations, focus restoration, keyboard viewport handling and registration validation must remain byte-identical in their owner blocks. A reduced-motion query disables new movement while preserving the final layered composition. There is no perpetual object spin, autoplay video or looping decorative animation.

## Shared depth

Add a class-scoped material layer for authenticated workspace surfaces. The outer pane gets a white upper rim and a low-opacity shadow cast down. Reuse a single updated assistant shadow token for composer and existing raised surfaces. New-dialog, active-navigation, primary-action and canteen-card selectors receive restrained highlights and short offset shadows. Do not change their position, dimensions, grid, colour semantics, hit targets, overflow or focus outlines. Do not tilt timetable text, account forms or admin data. On pressed controls the shadow compresses; all existing navigation/route motion retains ownership. This extends the dimensional vocabulary across the product without compromising task readability.

## Mobile and acceptance

At ≤767px use one column: copy and CTAs first, then a 320–360px stage. Scale the sculpture to roughly 210px, move the small vignettes toward the sides and retain the readable level demo panel in front. At 320px all real buttons remain at least 44px and no card causes horizontal scrolling. At a short 720px viewport prioritize the headline and CTA; extra illustration can continue below the fold. At reduced motion keep the physical pose, remove the settle and pointer updates.

Mandatory review uses the permitted CUA browser rather than an external Playwright driver. Capture current production-equivalent source before editing, then desktop 1440/1280 and phone 393/320 after building. Score all ten MotionSites rubric items; identify and fix the three weakest with exact changes, then capture again, for at most three rounds. Verify login open/close, blank field visibility, mode tabs, section links, privacy/filing visibility, reduced motion and pointer cleanup. Do not submit credentials, ask a real model or fabricate a real-device result. Run existing relevant front-end tests, static checks and one production build. Publish the exact candidate, verify all public HTTP resource hashes, keep backend/Caddy/env unchanged and queue only the exact deployed source for daily 05:00 Git processing.


## Final mobile refinement

The phone foreground vignettes use translateZ(170px)/scale(.74) and translateZ(200px)/scale(.76), so the blue sculpture does not cover their text. At 320px both vignette scales become .66. Example prose is 13px and its non-live note is 11px. A transform-based scale fallback preserves the composition on browsers without individual scale support. The final MotionSites self-review average is 8.39/10; this is an internal design review, not third-party certification.

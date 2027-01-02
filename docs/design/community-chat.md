# Community: a chat room for each brand

Drafted 2026-12-27. **Built: CM-01 to CM-06**, a room that works in development: nickname, rooms, posting, reading, deleting one's own messages, reporting with automatic hiding, blocking, the collector portal's screens, and the API for moderation. The screens for moderators and for appeals, and clean-up, are not built, and it is off in production until they are. The owner asked for community features, starting with a chat room for each brand, and settled the choices below in chat.

## Decided (CM-00, 2026-12-27)

| Question | Answer |
|---|---|
| Who may read and post? | Any signed-in collector, whether or not they own anything from the brand |
| What name do others see? | A new, unique public nickname. Never the display name: sign-up fills it with a real name |
| Who moderates? | The brand's team in its own room, and the platform in every room |
| Minimum age to post? | 13 |
| Is a room on for every active brand? | Yes; the platform can close one |
| Who may write as the brand? | Brand Admins only, shown as the brand with a badge. The log keeps who wrote it |
| How long are messages kept? | 12 months; removed ones and their reports 6 months after the decision, longer if the law asks. To confirm with the lawyer |
| What happens to messages when an account closes? | They stay, under "Former collector"; the person can ask for deletion |
| Who answers child-safety and threat reports, and how fast? | A named platform admin, within 24 hours |
| May someone whose birth date says under 13 read? | No. Someone who leaves the date empty can still read |

## What it adds

- **One room per active brand**, in the collector portal. Text only: no images, links, private messages or replies in the first version.
- **A nickname**, chosen before the first post.
- **Report** and **block** on every message.
- **A Community tab** in the brand portal, where the brand moderates its room and writes as the brand.
- **A platform queue** in the admin portal for reports from every room.

## Who can do what

| Person | Read | Post | Moderate |
|---|---|---|---|
| Signed out | No | No | No |
| Collector, birth date not given | Yes | No: asked for birth date and nickname first | No |
| Collector aged 13 or over | Yes | Yes | No |
| Collector whose birth date says under 13 | No | No | No |
| Collector suspended, under review or closed | No | No | No |
| Collector muted in a room | Yes | Not until the mute ends | No |
| Collector banned from a room | No | No | No |
| Brand Admin | Own brand's room | As the brand | Own brand's room |
| Brand Editor, Issuer and Viewer | Own brand's room | No | No |
| Platform admin | Every room | No | Every room |

- **Age** comes from the birth date on the Account page, which can be given only once, so a refused person cannot simply try another date. It is the person's own statement, not proof.
- **The room follows the brand's licence:** `DRAFT` has no room, `ACTIVE` is open, `SUSPENDED` is read-only, `TERMINATED` is closed.
- A suspended brand's room stays in the list, marked read-only.
- The person must be allowed to post **at the moment of posting**. Status, age, mute and ban are read from the database each time, not from the token.

## Nickname

- 3 to 20 characters: Latin letters, digits and underscore. This keeps out look-alike letters from other alphabets; more alphabets can follow.
- Unique whatever the capitals. Changeable once every 30 days. A given-up nickname is not free for others for 90 days, so nobody can pose as its last owner.
- Brand names and words such as "admin", "support" and "collectb" are refused.
- Anyone can report a nickname, by way of a message its owner wrote; it is one of the report reasons and never hides the message. Only the platform can force a new one.
- The Account page warns not to use a real name. Nothing is prefilled.
- Gifts, and later bids, between collectors ([collector-trading.md](collector-trading.md)) hide both sides. They must never show the nickname.

## Safety

Rooms mix adults with people aged 13 to 17, so these are part of the first version, not a later improvement.

- **No private contact:** no private messages, profile pages or member lists. Nobody can look a collector up.
- **Links, e-mail addresses and phone numbers are refused** before posting, with a reason. A determined person can get around this, so reporting still matters.
- **A blocked-words list** managed by the platform, with room for an outside checking service behind the same port later.
- **Ages are never shown,** to other collectors, to the brand or in the moderation screens. The platform admin sees "may be under 18" on a child-safety report only.
- **Reports** carry a reason: spam, insult, hate, threat, child safety, nickname, other. One per person and message; a later one corrects the reason, but never makes an urgent one ordinary. Threats and child safety go **straight to the platform** and hide the message at once; the brand sees only that it was removed. Other reports go to the brand and the platform.
- **Three reports from different collectors** hide a message until someone decides. Only reports made since the last moderator decision count, so a restored message is not hidden again by the next one. The same person reporting again adds nothing, except that making their report urgent opens it again, once.
- **Accounts younger than 24 hours cannot hide anything.** Their reports reach the queue, urgent ones included, but neither count towards the three nor hide a message at once. This makes it harder to silence people with new accounts.
- **One person's urgent reports hide at most 5 messages in 24 hours.** Further ones are recorded and count towards the three, but do not hide a message alone; otherwise one person could silence a room. Reports sent again as urgent count from then.
- **Nobody is told** who reported or blocked, how many reports there are, or whether a message was hidden or deleted.
- **Only the author of a message that is still shown can be blocked.** Otherwise the list of blocked people would tell who wrote a removed one. The report form therefore offers to block in the same step.
- **Until the platform queue has a screen** (CM-09), the only sign of an urgent report is a warning in the server log with the message id.
- **Messages written as the brand** can be reported, but not blocked or muted.
- **Limits:** 1 message every 3 seconds, 20 every 5 minutes; a moderator can switch on slow mode (1 message every 30 seconds).
- Removed messages are hidden, not deleted, so that evidence survives.

### Keeping moderation fair

A brand could use its powers to silence critics. So every removal, mute and ban needs a reason and is recorded with who did it. The platform sees them all and can undo them.

| Action | Brand | Platform |
|---|---|---|
| Remove a message, mute, ban | Own room | Every room, or all rooms at once |
| Release a message hidden by ordinary reports | Yes | Yes |
| Decide on threats and child safety | No | Yes |
| Restore a removed message | No | Yes |
| Lift a mute or ban | Only its own | Any |
| Close reports and leave the message as it is | Ordinary ones | All |
| Slow mode | Own room | Every room |

- **The platform has the last word.** Once it has restored a message or lifted a restriction, the brand cannot remove that message again, or restrict its author because of it. While a mute or ban is being appealed, the brand can lift it but not impose a new one over the same message.
- **The brand does not learn about threat, child-safety and nickname reports.** A message hidden for one is not in its list, and trying to decide on it gives the same answer as for a message that is removed already. Its log shows what the platform did in its room, without the reason, note or text. **Known limit:** a moderator who saw a message and then finds it gone from the room and the list, with no removal in the log, can guess that the platform has it.
- **A mute lasts 1 hour to 30 days. A ban lasts up to a year, or until it is lifted.** Both start from a message, so nobody has to be looked up.
- **A reason is told to the person, a note is for moderators only.**
- **The log is written once:** the database refuses changes to an entry.

The person concerned finds the decision and its reason under **Community decisions** on the Account page, and can ask the platform to look again, once per decision and while it is in force. This works while they are banned. When the platform undoes a decision directly, that also answers an open request. A restored message keeps its open threat and child-safety reports, so that they are still looked at.

## What must not leak

- Responses to collectors and brands never hold a collector id, user id, real name, e-mail address or age. **A message is the only handle:** block, report and mute all name a message, and the server finds the author.
- **One exception:** the platform queue can open the collector behind a reported message, because suspending an account needs it, and shows "may be under 18" on child-safety reports. Every such look is logged.
- The brand sees nicknames only, and nothing about what a collector owns.
- No list of who is reading, and no count of members.
- `GET /api/v1/brands/**` is open to signed-out visitors today. **Chat must not live under that path.** It gets its own, which requires sign-in by default.
- Message text is never written to logs, metrics or outbox events.
- Text is shown as plain text, never as HTML.

## Design

### Where things live

| Module | Adds |
|---|---|
| `collectb-community` (new) | Rooms, messages, mutes and bans, blocks, reports, moderation log. No sibling dependencies |
| `collectb-collector` | Nickname and its history: it is part of the collector's public profile. A port for reserved names, because brand names belong to Brand |
| `collectb-platform-api` | Endpoints, the changelog, and adapters for the ports below |
| Portals | Collector: rooms and nickname. Admin: brand Community tab and platform queue |

Ports owned by `collectb-community`:

- `ChatParticipantPolicy`, for collectors only: collector id, status, whether they are 13 or over, whether they may be under 18, whether they have a nickname, and account age. Never the birth date itself.
- `ChatBrandPolicy`: the state of a brand's room, from its licence.

Nicknames are joined in `collectb-platform-api` when a page of messages is built, in one lookup per page. A closed account shows as "Former collector" from the same lookup, so no event is needed. Brand staff and platform admins have no collector profile; their access comes from permissions alone.

### Tables

| Table | Holds |
|---|---|
| `chat_room` | One row per brand (`brand_id` is the key): `last_change`, `last_position` and slow mode; later closed by the platform or not. Created by the first message |
| `chat_message` | Room, author (a collector, or a brand with the user who wrote it), text up to 500 characters, time, state, `position` and `change_no`, the client's own message id |
| `chat_participant` | One row per collector, made when they accept the rules: which version and when. Also the row that posting and restrictions lock, so restricting somebody who never accepted must create it |
| `chat_restriction` | Mute or ban: collector, room (empty means every room), reason, by whom, until when, lifted or not |
| `chat_block` | Who does not want to see whom |
| `chat_report` | Message, reporter, reason, whether it counts towards hiding, and the decision that dealt with it; without one it is open. One per reporter and message |
| `chat_moderation_action` | Append-only: who did what to which message or person, and why |
| `chat_appeal` | A request to look again: decision, state, outcome. One per decision |

Message states: `VISIBLE → HELD` (reports) `→ VISIBLE / REMOVED`; `VISIBLE → REMOVED` (moderator); `VISIBLE` or `HELD → DELETED` (author, so a moderator cannot bring back what its author took away; the text is kept as evidence); `REMOVED → VISIBLE` (platform, on review). Removing a held message is not a change for readers: a second one would tell that it had been hidden first.

### New messages: polling first

The portal asks "what changed since number N" every 4 seconds while the room is on screen, more slowly when the room is quiet, and not at all when the tab is hidden.

- **Why not a live connection now.** The browser's standard event stream cannot send our access token, tokens last 15 minutes, and both portals reach the API through a proxy. Polling avoids all three and works with several API instances.
- **When to change.** When rooms are busy enough that the delay or the load is measured as a problem. Server-sent events can then replace the timer; the "since N" number stays the same.

**Numbering must follow the order of commits.** A database sequence does not: a later number can be saved first, and a reader who has already moved past it would miss the earlier message for ever. So each post or moderation step locks the room's row, takes `last_change + 1` and commits. Every change to a message, including a removal, gives it a new `change_no`, so removals reach open screens through the same question. `position` is set once and gives the order on screen.

**The rules for the "since" number:**

- The first load reads `last_change` *before* the messages and returns it. Anything that arrives twice is merged by message id.
- Changes come in `change_no` order. The number returned is the last one *looked at*, including messages left out because of a block; otherwise the reader would get stuck.
- Hidden and deleted messages come back as id and state, without text.
- Blocking, unblocking and new nicknames are not changes to a message. The portal reloads after a block or unblock; other people see a new nickname at their next reload.

The lock lets one post at a time into a room. That is acceptable because the transaction is short; the word check runs before it.

### When things happen at the same time

Lock order: the collector's `chat_participant` row, then the room. Posting takes both. Every mute, ban and lift takes the participant row. Reports, author deletes and moderator decisions on a message take the room.

| Case | Result |
|---|---|
| The same message is sent twice (bad connection) | The client's message id is unique per room and author (for brand messages, per user). It is looked up before the limits and word check, so a retry returns the first message and not an error. The same id with other text is a 409 |
| A ban lands while the person is posting, in one room or all | Restrictions and limits are read after the participant lock, so nothing gets in after the ban |
| One person posts in two rooms at once | The participant lock puts them in turn, so the limits hold |
| Two people send the third report together | The room lock puts them in turn, so the count is right |
| Two moderators act on one message | The second gets a 409 |
| A brand role is taken away | Tokens keep brand roles for up to 15 minutes, as everywhere else on the platform |

### API sketch

| Endpoint | Purpose |
|---|---|
| `PUT /api/v1/collectors/me/nickname` | Choose or change the nickname |
| `GET /api/v1/community/rooms` | Rooms of active and suspended brands |
| `GET /api/v1/community/rooms/{brandId}` | Room, and whether I can post, with the reason if not |
| `GET …/messages?before=` and `?since=` | Older messages; changes since N |
| `POST …/messages` | Post |
| `DELETE …/messages/{id}` | Delete my own |
| `POST …/messages/{id}/report`, `/block-author` | Report the message, or with the reason `NICKNAME` its author's name; block |
| `GET /api/v1/community/me/decisions`, `POST …/{id}/appeal` | Decisions about me; ask for another look. Works while banned |
| `POST /api/v1/community/me/rules` | Accept the community rules |
| `GET /api/v1/community/me/blocks`, `DELETE …/{blockId}` | My blocks |
| `…/rooms/{brandId}/moderation/…` | `reports`, `restrictions`, `log`; `messages/{id}/remove`, `release`, `close-reports`, `mute-author`, `ban-author`; `restrictions/{id}/lift`; `slow-mode`. To come: reading the room and writing as the brand (CM-08) |
| `/api/v1/admin/community/…` | The same for every room, and `messages/{id}/restore`, `appeals`, `appeals/{id}/uphold` and `reverse`, mutes and bans in all rooms. To come: reading the rooms, forced nickname change, closing a room, opening the collector behind a report (CM-09) |

A message, room or brand the caller may not see gives the same 404. The moderation endpoints give a 403 for every brand that is not the caller's, whether it exists or not.

### Permissions

| Permission | Given to | Meaning |
|---|---|---|
| `CHAT:PARTICIPATE` | Collector | Read and post |
| `CHAT_ROOM:READ` | Brand Admin, Editor, Issuer and Viewer, for their brand only | Read |
| `CHAT_ROOM:MODERATE` | Brand Admin, for their brand only | Moderate and write as the brand |
| `CHAT:MODERATE_ANY` | Platform Admin | Every room, and platform-wide bans |

`CHAT_ROOM:READ` does not exist yet; it comes with the screen that uses it (CM-08).

- The two brand permissions are not enough alone: the brand scope is always checked too. `brandScopeAuthorizationService` compares role names, so each check lists the roles it allows.
- `/api/v1/admin/**` also requires `PLATFORM_BRAND:MANAGE` or `PLATFORM_IDENTITY:MANAGE`. Platform Admin has them; a separate moderator role later would need that rule widened.
- Mutes and bans in all rooms, and ending them, need the same step-up as other platform administration (M-04). Moderating single messages does not, so that it stays fast.

### Screens

- **Collector portal:** "Community" joins the main menu with the list of rooms. Each brand's collections link to its room. Nickname, blocked people and community decisions sit on the Account page.
- **Brand portal:** a Community tab beside the existing brand tabs, with the live room, reports, muted and banned people, and the log.
- **Admin portal:** a reports queue, child safety and threats first.

## Before it goes live

Chat stays **switched off in production** (`collectb.community.enabled`, off by default) until these are done:

1. **A lawyer has looked at it.** Taking part from 13 raises children's privacy and online-safety rules that differ by country; in parts of the EU the age for a child's own consent is above 13. Also to ask: duties to report illegal content, how removals must be explained, and what to do with an account whose owner says they are under 13. Today sign-up accepts such an account.
2. **Someone answers reports.** Child-safety and threat reports need a named person and a response time.
3. **Community rules** are published, and accepted before the first post. A first text is in the collector portal (`ChatRules.tsx`); the lawyer should see it.
4. **The blocked-words list is complete.** Today it is ten English words in `application.properties`.
5. The API's `collectb.community.enabled` and the portal's `NEXT_PUBLIC_COMMUNITY_ENABLED` are both set.

## Work breakdown

| # | Task | After |
|---|---|---|
| CM-01 (built) | Nickname: rules, reserved names, history, API and Account page | |
| CM-02 (built) | `collectb-community` module: tables, rooms, ports and adapters, permissions, off switch | |
| CM-03 (built) | Post, read, delete my own, accept the rules; numbering, limits, word and contact check, "Former collector", with race and leak tests | 1, 2 |
| CM-04 (built) | Collector portal: rooms list, room, accepting the rules | 3 |
| CM-05 (built) | Report and block, automatic hiding, routing of urgent reports; their buttons in the room | 4 |
| CM-06 (built) | Moderation API: remove, release, restore, close reports, mute, ban, slow mode, log, decisions and appeals, with the ban race test | 5 |
| CM-07 | Collector portal: community decisions and asking for another look | 6 |
| CM-08 | Brand portal Community tab, and writing as the brand | 6 |
| CM-09 | Platform screens: queue, appeals, bans in all rooms; forced nickname change, closing a room | 6 |
| CM-10 | Clean-up of old messages; deletion on request | 3 |

Tasks 1 to 4 give a room that works in development. **5 to 10 are needed before real users.**

## Later ideas, not planned

Announcements pinned by the brand, reactions, polls, rooms per collection, an owner badge (it would reveal what someone holds, so only if they choose it), notifications (needs E-08), and pictures (needs image checking).

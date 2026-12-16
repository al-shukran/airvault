# Lumio Marketplace: Spec (approved 2026-12-14; nothing built)

Decision (2026-12-14): the design is approved as drawn, including the recommendation the frames draw for each decision listed below as open.

Code cited at 5b59c15bf. Frames: 1 px = 1 dp; 360 x 780 at 100%, 360 x 640 at 200% (Android non-linear font scale). Status bar 40 dp.
Page: [review.html](review.html). Clickable: [prototype.html](prototype.html).

## Decisions Already Made
- Decision (2026-12-14): injected provider in an in-app browser; any dApp address can be opened. Solana and EVM apps.
- Decision (2026-12-14): no Algorand app is listed, and the browser offers no Algorand wallet to sites, because Lensly signs only Algorand payments and asset transfers.
- Decision (2026-12-07): #2761 approval or permit amount edit is linked from this feature; Unlimited is the default choice when the app asks for it; Lensly shows the amount it signs.

## Decisions (Approved)
Decision (2026-12-14):
- The Explore tab is the marketplace. Chains and data providers are one child screen, Network. No screen is titled "Marketplace".
- Trading key: listed sites only, after a warning. Unlisted sites get no trading key; a recognised approval shows "Trading Key Refused" and never reaches Lensly.
- Jupiter is listed with Lensly's unknown-program warnings. The sign sheet states that neither phone can confirm the amounts. No Lensly change.
- The list holds only apps that passed the automated app tests. The app names in the frames are candidates. A failed app can still be opened by typing its address, as an unlisted site.
- Solana: Lumio signs what the site built and states the time limit. The two scans are timed on real phones after signing is built; until then, a request with more than one transaction is refused.

- Positions on app servers: Lumio asks Hyperliquid and Lighter for all accounts when Explore opens, connected or not. This sends every account's address to those companies; the review page says so.
- Loans: only the number is shown (health factor or loan to value). No loan warning.
- Positions do not count in the Portfolio total in this round.

The decisions the first line calls open are approved as drawn (review.html, Further Decisions): a link to an unlisted site asks first; Recent keeps five entries, with Clear; Bridge and Real-World Assets are listed.

## Positions (added 2026-12-14)
Decision (2026-12-14): current positions show on every area of the marketplace.

Placement: the figure sits on each task row of Explore, not in a separate block. The page gains no new block, the four tasks stay in place, and the per-app amounts are one tap down.

| Area | What shows |
|---|---|
| Explore, Trade Perps row | profit or loss of the open positions read, and the number open |
| Explore, Swap row | nothing: a swap leaves no standing position |
| Explore, Lend and Borrow row | value supplied, value owed |
| Explore, Stake row | value and amount staked |
| Category page | each app once, its positions on its own row (see Rows on a Category With Positions) |
| Position detail (new route) | account, network, each asset and value (perps: size, profit or loss, liquidation price), source and age, Open <app> |

Structure:
- Explore keeps four tasks and one More row, so it stays calm; a row names three apps and counts the rest.
- More (new route) lists Yield, Restaking, Bridge, NFTs, Names, Multisig and Voting, and Real-World Assets.
- An app that runs on Avalanche or Polygon (BENQI, LFJ, QuickSwap) sits under the Ethereum chip; its row, browser bar, connect sheet and account list name that network.
- An app with no official logo that could be fetched shows its initial in the disc (Magic Eden).
- A category page lists every app once; no "show all" step. Swap, Bridge, NFTs, Names and Multisig and Voting are grouped by chain, most used first (a judgement, not a measure).
- Positions show only on Perps, Lend and Borrow, Stake, Yield, Restaking and Real-World Assets. An app with no reader is marked "Positions not read" on its row.
- An app listed under one chain family can serve others (Stargate, Across, Ethena): it shows under Ethereum only.
- Jupiter Lend shares jup.ag with Jupiter: one origin, one connect permission.

### Rows on a Category With Positions
Decision (2026-12-14): each app appears once, with its position beside its logo; there is no separate positions block. Applies to Trade Perps, Lend and Borrow, Stake, Yield, Restaking and Real-World Assets.
- One list across chains, no chain headings. With the All chip each logo carries its chain's mark (17 dp disc, 11 dp mark, lower right corner); with a chain chip the list is filtered and the mark is not drawn.
- Order: apps with a position, largest first; then apps whose read failed; then the rest in order of use (a judgement). Size is the dollar value supplied (lending), staked (staking) or the notional of the open positions (perps); debt does not count. An app whose position has no price sorts after the priced ones.
- Loading, offline and nothing held: order of use. The list is sorted once, when every read has ended, and does not move under the finger after that until it is read again.
- Balances hidden: amounts are dots; the order stays by size.
- Row with a position: name, then one line per asset or trade, health factor or loan to value; the domain is on the options sheet, the browser bar and Position Details. Every other row: name, then domain and status.
- Tap: opens the app. Press and hold (row with a position only): a sheet with the app's name, domain and chain, "Open <app>" and "Position Details". Scrim, swipe down and system Back close it, list and scroll unchanged. Close (×) in an app opened from the sheet returns to the category.
- A row without a position has no options: opening is the only action it has.

Accessibility of the hold: the row is one node (name, chain, then each figure with its label). In Compose use combinedClickable(onClick, onLongClick, onLongClickLabel = "Show options") and add semantics customActions "Open <app>" and "Position Details", so TalkBack and Switch Access reach both without holding. The menu key and Shift+F10 open the sheet on a keyboard. Retry is its own focus stop. Nothing on screen says a row can be held (no new hint was asked for).

States, rules for the build:
- Has: figures on the row. Loading: a grey bar on each app being read and "Reading positions…", never zeros. Read failed: "Positions could not be read." on the row with Retry; an Explore total that misses one app is marked Incomplete. None: "No position found" on the row, only for an app that was read. Not readable: "Positions not read" on the row. Offline: "Positions could not be read." on each app that would be read, without Retry.
- With an earlier reading, a failed read shows it with its time, as Portfolio does for old prices (see Failed Read With an Earlier Value).
- Hidden balances (HomeAsset.MASK, lumio/src/main/java/app/lumio/home/HomeAsset.kt:111) cover every position figure; counts, health factor, loan to value and liquidation price still show.
- Fiat: the value only where Lumio has a price for the asset, formatted as Portfolio formats it; with no price, the token amount alone.
- Totals and rows cover all accounts of the current wallet; the detail names the account (frames: Demo 0).
- stETH and wstETH are tokens and can also appear in Portfolio; positions do not count in any Portfolio total.
- Health factor (Aave) and loan to value (Kamino) are plain numbers: no colour, threshold or warning text.
- At 200% font the figure moves under the row's text, and the detail's foot note scrolls with the page.

How each app would be read (none checked):

| App | Lumio | How |
|---|---|---|
| Aave | Read | Pool account data (health factor) and the supply and debt token balances, on chain, through the EVM provider set in Lumio. |
| Compound | Read | Supplied, borrowed and collateral balances of each market contract, on chain. |
| Sky | Read | Balance of the savings token, on chain. |
| Morpho | Not read | A position is found by market id, and the chain does not list an account's markets. It would need Morpho's own index. |
| Kamino | Read | The account's lending accounts from the Solana program, through the Solana provider. |
| Lido | Read | stETH and wstETH token balances, on chain. |
| Hyperliquid | Read | Account state from Hyperliquid's own server, for every account when Explore opens. Every account's address goes to Hyperliquid. |
| Lighter | Read | Account state from Lighter's own server, by Ethereum address, for every account when Explore opens. Every account's address goes to Lighter. |
| Aster | Not read | Its account server asks for an API key made by the person. |
| GMX | Read | Open positions from the GMX reader contract, on chain. |
| dYdX | Not read | Positions sit under a dYdX chain address that Lumio does not have. |
| Spark | Read | Built like Aave: pool account data and token balances, on chain. |
| ether.fi | Read | eETH and weETH token balances, on chain. |
| Rocket Pool | Read | rETH token balance, on chain. |
| Jito | Read | JitoSOL token balance, through the Solana provider. |
| Marinade | Read | mSOL token balance, through the Solana provider. |
| Ethena | Read | sUSDe token balance, on chain. |
| Ondo | Read | USDY and OUSG token balances, on chain. |
| Fluid, Venus, Euler, Jupiter Lend, Save | Not read | No reader is designed; each needs its own. |
| Drift, Phoenix, Pacifica, Gains | Not read | No reader is designed. |
| Sanctum | Not read | Staking there gives many different tokens; no reader is designed. |
| Pendle, Yearn | Not read | Positions are held per market or vault; no reader is designed. |
| Lista DAO, BENQI, Stader Labs, Symbiotic, Convex Finance, Frax, Exponent | Not read | No reader is designed. |
| Swap apps | Nothing to read | A swap leaves no position. Open limit orders are not read. |
| Bridge, NFT, name, multisig and voting apps | Nothing to read | No standing position. NFTs and names are things owned and are not shown here. |

## Screens and Code
| Screen | Today | Change |
|---|---|---|
| Explore | lumio/src/main/java/app/lumio/ui/explore/ExploreScreen.kt:115; data ExploreRoutes.kt:28-58; tab label ShellRoutes.kt:174; NavHost LumioNavHost.kt:672 | body becomes field, chips, tasks, note, Network row, Recent, Learn AirVault. Header controls unchanged |
| Network | the two groups of ExploreScreen.kt | new child route, same rows and destinations (SETTINGS_NETWORKS, DATA_PROVIDERS, provider page) |
| Categories, results under the field | none | new, lumio/.../ui/market/ |
| In-app browser, its bar and strips | none | new; WebView in lumio/ only |
| Connect, account list, sign, approve, amount, trading key, refused, leaving sheets | ui/kit/ClearAirSheet.kt:55 | new content on the existing sheet |
| Show to Lensly | ui/send/SendPages.kt:724-738 | reused; 3-step bar, time-limit line (Solana only), "Cancel Request" |
| Scan the signature | ui/send/SendScreens.kt:56-75 | reused; new body sentence |
| Expired, load failed | none | new, built from the kit |
| Positions on Explore and the category pages, position detail; More and the seven category pages under it | none | new, lumio/.../ui/market/; reading code in lumio/ and chains/*/wallet only |
| Home, Accounts, Portfolio, app lock, Networks, Data Providers, Blockscout, header search | existing goldens | none |
| Settings | existing golden | one row, Connected Sites, after Token Approvals |
| Connected Sites and the Disconnect sheet | none | new |
| Sign, message, typed data, permit, network and refusal sheets; send results | ui/kit/ClearAirSheet.kt:55, the existing outcome layout | new content on existing parts |
| mempool.space page, Learn articles | ui/settings/ProviderPage.kt; ui/explore/LearnArticles.kt | none; drawn from code because no golden exists |
Lensly and shared/: no change.

## Layout, Top to Bottom (dp at 100%)
- Status bar 40. Top bar 48 min (ClearAir top bar; back or close 42 x 48, title topBar, search/lock 42 x 48). Screen side margin 20.
- Explore: header / field (top margin 4) / chips (10 above) / task rows / app note (8 above) / Network row between two hairlines (12 above) / "Recent" with "Clear" (max 5 rows) / "Learn AirVault" rows / tab bar 82. The body scrolls.
- Category with positions: chips / one list (6 above) / note. Other categories: chips / per family: group head (16 above, 2 below, mark 14 + eyebrow, gap 8) / app rows / note. A chain with no listed app: big disc, "No <Chain> App", one sentence, "Show All Chains".
- Browser bar: close 42 / host (rowTitle, centred, wraps) over chain mark 14 + "Chain · Account" (caption) / app lock 42; 1 dp hairline below. Then the unlisted or returned strip, then the web view to the bottom. No tab bar.
- Strip: raised background, padding 10 x 20, gap 10, icon + title (rowTitle) + line (caption).
- Sheet: scrim over the whole screen; top offset 64 (40 at 200%); radius 28 top; grab 36 x 4 (10 above, 8 below); head = disc 36 + title (titleL), gap 12; rows; footer. The body scrolls, the footer is pinned.
- Account list: back + eyebrow "<host> · <Chain>" / "Which Account?" (titleL) / rows (disc with initials, name, short address, radio) / caption.
- Amount: head / two radio rows / with "Set an Amount", a field under it indented 32 (value rowValue, unit label) / footer "Done", "Go Back".
- Order in sign, approve, trading key, unlisted connect: head, warning, rows, notes. At 200% the footer note moves to the end of the scrolling body.
- Footer: padding 8 / 18 / 12; note (caption, 9 below); primary pill min 46; text action min 48.

## Components
| Component | Size | Colours |
|---|---|---|
| Field (new) | min height 48, radius 14, padding 8 x 14, gap 10, search glyph 22; multi-line, clear X when filled | raised; hint ink2, text ink |
| Chip (new) | visual min 32, padding 2 x 13, pill, gap 8, wraps; touch target 48 | off: hairline border, ink2; on: primary fill, onPrimary |
| Row (ClearAirRow.kt:91) | min 62, padding 10 v, disc 36, logo 22 (radius 5), gap 12, divider from x 48 | disc raised; Aave disc #FBF6EC and Hyperliquid disc #151317 in both themes (their marks vanish otherwise) |
| Task and Network glyphs | 20 in a 36 disc | ink |
| Chain mark on a logo (new) | disc 17, mark 11, offset 3 past the lower right of the 36 logo disc | page background disc |
| Row options sheet | the existing sheet: head (logo, name, domain and chain), two rows, min 62, divider full width | as Sheet |
| Radio | 20, ring 2, dot inset 3 | ink; unselected at 55% |
| Step bar | 3 diamonds 8, height 24, inset 27 | done ink, current spark with halo, next ink3 outline |
| Warning | "!" 16 + label text, gap 8, padding 12 top 4 bottom | sparkText |

## Text Roles
| Role | sp / line | Family, weight | Used for |
|---|---|---|---|
| topBar | 18 / 21 | Archivo wdth 114, 700 | screen titles |
| titleXL | 26 / 30 | Archivo wdth 114, 700 | Show This to Lensly, This Request Expired |
| titleL | 20 / 25 | Archivo wdth 114, 700 | sheet titles, empty-state titles |
| rowTitle | 15 / 20 | Archivo wdth 114, 600 | row titles, host, values, Clear, Change |
| button | 15.5 / 20 | Archivo wdth 114, 600 | buttons and text actions |
| body | 15 / 22 | Archivo wdth 92, 400 | field text, explanations |
| small | 13 / 18 | Archivo wdth 92, 400 | row keys, sheet notes |
| caption | 12.5 / 17 | Archivo wdth 92, 400 | row lines, footers, notes |
| rowValue | 14 / 20 | JetBrains Mono, 500 | amounts, fee |
| address | 13.5 / 20 | JetBrains Mono, 400 | addresses (groups of 4) |
| addressB | 13.5 / 20 | JetBrains Mono, 700 | first and last group |
| label | 13 / 18 | Archivo wdth 92, 600 | warnings, chips |
| eyebrow | 11 / 14 | Archivo wdth 92, 600 | group heads (capitals) |

Colour tokens (ClearAirColors.kt:56 and :76), day / night:

| Token | Day | Night |
|---|---|---|
| background | #FBF6EC | #151317 |
| sheet | #FFFDF8 | #1F1C22 |
| raised | #F2ECE0 | #2A262E |
| hairline | #E6DDCC | #36313B |
| ink | #2B2530 | #F5EFE4 |
| ink2 | #665E6B | #ABA3AE |
| ink3 | #706973 | #938B96 |
| primary | #2B2530 | #FBF6EC |
| onPrimary | #FBF6EC | #2B2530 |
| spark | #F2A14A | #F2A14A |
| sparkText | #94500C | #F2A14A |
| vaultBlue | #2A56A8 | #8DBBFF |
| rose | #B3261E | #FF8A80 |
| scrim | rgba(43,37,48,.34) | rgba(5,4,6,.58) |

## Texts With a Variable Part
In every text, the host, network, account, token and amount shown in a frame stand for the values of that site and request. The frames draw one app each; every listed app and unlisted site uses the same texts.

| Screen | Text |
|---|---|
| Connect, listed and unlisted | "Connect to <host>?" / "<host> can see this address and its public balances, and can ask you to sign." (listed sites) |
| Account list | "<host> · <network>" / "Which Account?" / "Only accounts that can use <network> are listed." |
| Browser bar | host, then "<network> · Not Connected" or "<network> · <account>". The network is Avalanche for BENQI and LFJ, Polygon for QuickSwap, else the chain |
| Web area | the site's own page. "<host> draws this area. Lumio does not." is a mockup label, not app text |
| Page that did not load | "<host> Did Not Load" over the text of Site Did Not Load |
| Trading key refused | "From <host>" / "<host> asked to let a key trade without Lensly. Lumio does not allow that for a site that is not in its list, so it did not pass the request to Lensly." |
| Signatures handed back | "Signature Given to <host>" or "Signatures Given to <host>" / "Check the result on the site." |
| Disconnect | "Disconnect <host>?" / "<host> has to ask again before Lumio gives it this address." |
| Position detail with an earlier figure | "<App> could not be read again. These figures are as of <time>." / "Read from <source> · As of <time>" |

## The Field: What Typed Text Does
| Typed | Under the field | Enter |
|---|---|---|
| nothing | chips, tasks, Network, Recent, Learn AirVault | nothing |
| text with no dot, slash or colon | listed apps whose name contains it (2 characters or more); else "No App Named" | opens the app if exactly one matches |
| the exact listed domain, with or without www. or https:// | that app | opens it |
| any other host with a dot, no spaces | "Open <host>", "Not in Lumio's list" | opens the unlisted-site flow |
| http:// or another scheme (ftp:, javascript:, data:, file:, mailto:, wc: and the like) | "Not a Secure Address" | nothing |
| anything else | "No App Named" | nothing |
- <host> is what the web view will load: lower case, without path, query or user part; a port is kept; a non-ASCII label shows in punycode.
- The field wraps over as many lines as the text needs. A domain is never shortened or cut anywhere.
- Typing searches all chains; the chip filter applies to the list, not to results. Nothing typed is sent anywhere before the person opens it.

## Behaviour (all new)
- The app list is filled by apps that pass the automated app tests. A task or chain with no passing app is not shown on Explore; its category view says no app is listed. An app that is not on the list is unlisted everywhere (strip, connect warning, no trading key).
- Explore opens on the All chip; the filter is not stored; it also filters Recent, and a category opens with it.
- "Clear" removes Recent at once, without a confirmation.
- Connect is asked once per origin. "Change" lists only the accounts of that chain; choosing one returns to Connect.
- Approve: "Change" opens the amount choice. "Done" is off until the field holds a number above zero; the token's own decimals limit it (not checked against a token list).
- The "Neither Lumio nor Lensly can confirm the amounts" warning is for a program neither app reads (Jupiter today).
- A recognised trading-key approval: listed site shows the warning sheet; unlisted site is refused. An unrecognised format is a generic sign request.
- After Solana signing is built: time the two scans of a Solana request on real phones. Until then, a request with more than one transaction is refused.
- "Not in Lumio's list" hosts get the strip for the whole visit and the warning on connect.
- A link from the opened site to an unlisted host is held behind the Leave sheet. Permission never carries across origins.
- Sign requests are drawn from the bytes received, never from page text. Unreadable: say so first. Unsupported types are refused and never reach Lensly.
- Solana: the blockhash is checked when the reply is read; if it is too old the site gets an error and Request Expired shows.
- "Signature Given to <host>" after sign-only; "Sent to Solana" (or the network) when the site asked Lumio to send.
- The in-app browser's website data and Recent are deleted when the wallet is removed, which includes a Duress Password erase and a Lumio reset. A lock does not delete them.
- Provider only in the top frame of an https origin. Host comes from the WebView.
- Back in the browser goes back in the site's history, then closes. Close always leaves. App lock covers the browser and drops a request in progress.
- Close rule: Close (×) returns to the screen the app or site was opened from (category page or More, Explore with its typed text or Recent, position detail) with that screen's chain filter and scroll position, never to Explore by default. It is the same for every app, unlisted sites, a page that did not load (also after Try Again) and a link followed to another site: the first origin stays. Back from the browser's first page does the same.
- Back and dismiss: a sheet or step that was answered (Connect, Don't Connect, Refuse, Cancel Request, account choice, amount, the reply from Lensly) is not reopened by Back. Leaving a category page restores the screen under it as it was left, filter and scroll included; a filter change is not a step in Back. In the build each screen keeps its own list state on the back stack.

## Platform
Compose: ClearAirTheme roles as above; edge-to-edge insets as other Lumio screens; sheet and page motion reuse ClearAirMotion (no new motion; respect reduced motion).
RTL: layout mirrors; hosts and addresses stay left-to-right. Accessibility: 48 dp targets (chips and Change included), heading() on titles and group heads,
TalkBack reads the host and "not in Lumio's list" together, warnings are read before the rows, addresses are spelled by group.

## Rule Conflicts Resolved
- Perp signing memory says the perps client path is Rabby's QR keyring, not a Lumio relay: the browser is added beside it; the Rabby path is not touched.
- "One app's page": the app's page is its own website in the browser. No Lumio information page per app.
- "Real official logo" vs night contrast: paper or dark backdrop behind the two marks, mark unchanged.
- "Before = real screenshots": only Explore has a before (night, 100%). No day or 200% golden of Explore exists.

## Deviations From the Design System
New: chips, address field, browser bar, strips, web placeholder, task and Network glyphs, the chain mark on a logo, a long press on a row. ink3 uses the code value (#706973 / #938B96). Lumio copy here writes "cannot"; "Don't Connect" and Lensly's "didn't" line keep today's contractions.

## Consequence to Know
A rate-limited or failing data provider was visible on Explore; it now shows one tap down, on Network.

## Not Checked
Injected standards (EIP-1193, EIP-6963, Wallet Standard); Lighter and dYdX signing; trading-key approvals and their powers; WebView origin limits; QR time against Solana's limit; official status of each domain. No app tested.
Sample values: fee, program, spender, key and account addresses, account names, the large-font token amount, the long domain, app.pendle.finance.

## Measured (dp: x, y, width, height), Light Theme
| Frame | Element | 100% | 200% |
|---|---|---|---|
| explore | cats | [20, 184, 320, 376] | [20, 239.8, 320, 964.3] |
| explore | chips | [20, 140, 320, 44] | [20, 187.2, 320, 52.6] |
| explore | field | [20, 92, 320, 48] | [20, 92, 320, 95.2] |
| explore | networkRow | [20, 615, 320, 62] | [20, 1325.1, 320, 122.6] |
| explore | posNote | [20, 518, 320, 42] | [20, 1096.2, 320, 107.9] |
| explore | recent | [20, 678, 320, 162] | [20, 1448.7, 320, 232.6] |
| lend | chips | [20, 88, 320, 44] | [20, 110, 320, 52.6] |
| lend | positions | [20, 132, 320, 924] | [20, 162.6, 320, 1960] |
| opts-aave | chips | [20, 88, 320, 44] | [20, 110, 320, 52.6] |
| opts-aave | positions | [20, 132, 320, 924] | [20, 162.6, 320, 1960] |
| opts-aave | sheet | [0, 562, 360, 218] | [0, 388.2, 360, 251.8] |
| pos-aave | primary | [18, 722, 324, 46] | [18, 576.5, 324, 51.5] |
| swap | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| swap | positions | [20, 132, 320, 46] | [20, 140.6, 320, 145.3] |
| perps | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| perps | positions | [20, 132, 320, 582] | [20, 140.6, 320, 1183.9] |
| stake | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| stake | positions | [20, 132, 320, 440] | [20, 140.6, 320, 868.2] |
| more | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| yield | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| yield | positions | [20, 132, 320, 378] | [20, 140.6, 320, 775.1] |
| restaking | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| restaking | positions | [20, 132, 320, 68] | [20, 140.6, 320, 128.6] |
| dao | chips | [20, 88, 320, 44] | [20, 110, 320, 52.6] |
| bridge | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| nft | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| names | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| rwa | chips | [20, 88, 320, 44] | [20, 110, 320, 52.6] |
| rwa | positions | [20, 132, 320, 68] | [20, 162.6, 320, 128.6] |
| entry | field | [20, 92, 320, 48] | [20, 92, 320, 55.6] |
| entry | openRow | [20, 172, 320, 62] | [20, 193.6, 320, 125.3] |
| found | apps | [20, 172, 320, 62] | [20, 193.6, 320, 89.3] |
| found | field | [20, 92, 320, 48] | [20, 92, 320, 55.6] |
| search | field | [20, 92, 320, 48] | [20, 92, 320, 55.6] |
| search | msgTitle | [29.4, 252, 301.3, 25] | [28, 259.6, 304, 85] |
| insecure | field | [20, 92, 320, 48] | [20, 92, 320, 95.2] |
| insecure | msgTitle | [65.1, 252, 229.8, 25] | [28, 299.2, 304, 85] |
| offline | cats | [20, 251, 320, 364] | [20, 372.4, 320, 890.3] |
| offline | chips | [20, 140, 320, 44] | [20, 187.2, 320, 52.6] |
| offline | field | [20, 92, 320, 48] | [20, 92, 320, 95.2] |
| offline | networkRow | [20, 670, 320, 62] | [20, 1383.7, 320, 122.6] |
| offline | posNote | [20, 573, 320, 42] | [20, 1121.5, 320, 141.3] |
| offline | recent | [20, 733, 320, 162] | [20, 1507.3, 320, 232.6] |
| b-jup | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| b-jup | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| c-jup | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| c-jup | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| c-jup | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| c-jup | sheet | [0, 347, 360, 433] | [0, 40, 360, 600] |
| picker | accounts | [20, 611, 320, 124] | [20, 357.8, 320, 187.6] |
| picker | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| picker | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| picker | sheet | [0, 506, 360, 274] | [0, 235.3, 360, 404.7] |
| sign | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| sign | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| sign | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| sign | sheet | [0, 267, 360, 513] | [0, 40, 360, 600] |
| sign | warn | [20, 355, 320, 40] | [20, 163, 320, 142.5] |
| approve | amountRow | [20, 493, 320, 45] | [20, 558.9, 320, 138.8] |
| approve | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| approve | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| approve | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| approve | sheet | [0, 212, 360, 568] | [0, 40, 360, 600] |
| approve | warn | [20, 317, 320, 40] | [20, 272.1, 320, 107.9] |
| amount | choice | [20, 542, 320, 124] | [20, 275.3, 320, 245.3] |
| amount | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| amount | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| amount | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| amount | sheet | [0, 462, 360, 318] | [0, 85.6, 360, 554.4] |
| amountset | amountField | [52, 610, 288, 48] | [52, 476.9, 288, 53.1] |
| amountset | choice | [20, 484, 320, 124] | [20, 229.6, 320, 245.3] |
| amountset | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| amountset | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| amountset | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| amountset | sheet | [0, 404, 360, 376] | [0, 40, 360, 600] |
| approveamt | amountRow | [20, 493, 320, 45] | [20, 560.9, 320, 99.2] |
| approveamt | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| approveamt | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| approveamt | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| approveamt | sheet | [0, 212, 360, 568] | [0, 40, 360, 600] |
| approveamt | warn | [20, 317, 320, 40] | [20, 272.1, 320, 107.9] |
| tradekey | domain | [53, 45.5, 254, 20] | [53, 44, 254, 72] |
| tradekey | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 113.3] |
| tradekey | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| tradekey | sheet | [0, 313, 360, 467] | [0, 40, 360, 600] |
| tradekey | warn | [20, 418, 320, 58] | [20, 272.1, 320, 177.1] |
| qr | primary | [18, 674, 324, 46] | [18, 493, 324, 87] |
| qr | warn | [20, 436.5, 320, 34] | [20, 112, 320, 69.3] |
| returned | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| returned | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| returned | strip | [0, 89, 360, 57] | [0, 118.3, 360, 158.6] |
| unlisted | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| unlisted | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| unlisted | unlisted | [0, 89, 360, 57] | [0, 151.6, 360, 122.6] |
| connectx | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| connectx | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| connectx | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| connectx | sheet | [0, 319, 360, 461] | [0, 40, 360, 600] |
| connectx | unlisted | [0, 89, 360, 57] | [0, 151.6, 360, 122.6] |
| connectx | warn | [20, 407, 320, 58] | [20, 62, 320, 177.1] |
| tradekeyx | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| tradekeyx | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| tradekeyx | primary | [18, 722, 324, 46] | [18, 576.5, 324, 51.5] |
| tradekeyx | sheet | [0, 560, 360, 220] | [0, 166.6, 360, 473.4] |
| tradekeyx | unlisted | [0, 89, 360, 57] | [0, 118.3, 360, 122.6] |
| longentry | field | [20, 92, 320, 104] | [20, 92, 320, 372.3] |
| longentry | openRow | [20, 228, 320, 117] | [20, 510.3, 320, 377.3] |
| longconnect | domain | [53, 44, 254, 80] | [53, 44, 254, 288] |
| longconnect | domainBar | [51, 40, 258, 105] | [51, 40, 258, 362.6] |
| longconnect | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| longconnect | sheet | [0, 219, 360, 561] | [0, 40, 360, 600] |
| longconnect | unlisted | [0, 146, 360, 57] | [0, 403.6, 360, 122.6] |
| longconnect | warn | [20, 407, 320, 58] | [20, 62, 320, 177.1] |
| refused | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| refused | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| refused | primary | [18, 722, 324, 46] | [18, 541, 324, 87] |
| refused | sheet | [0, 560, 360, 220] | [0, 170.8, 360, 469.3] |
| expired | primary | [18, 722, 324, 46] | [18, 576.5, 324, 51.5] |
| failed | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| failed | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| failed | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| leaving | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| leaving | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| leaving | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| leaving | sheet | [0, 492, 360, 288] | [0, 197.4, 360, 442.6] |
| xcom | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| xcom | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| xcom | unlisted | [0, 89, 360, 57] | [0, 151.6, 360, 122.6] |
| cleared | cats | [20, 184, 320, 376] | [20, 239.8, 320, 964.3] |
| cleared | chips | [20, 140, 320, 44] | [20, 187.2, 320, 52.6] |
| cleared | field | [20, 92, 320, 48] | [20, 92, 320, 95.2] |
| cleared | networkRow | [20, 615, 320, 62] | [20, 1325.1, 320, 122.6] |
| cleared | posNote | [20, 518, 320, 42] | [20, 1096.2, 320, 107.9] |
| explore-pos-none | cats | [20, 184, 320, 364] | [20, 239.8, 320, 923.6] |
| explore-pos-none | chips | [20, 140, 320, 44] | [20, 187.2, 320, 52.6] |
| explore-pos-none | field | [20, 92, 320, 48] | [20, 92, 320, 95.2] |
| explore-pos-none | networkRow | [20, 603, 320, 62] | [20, 1284.4, 320, 122.6] |
| explore-pos-none | posNote | [20, 506, 320, 42] | [20, 988.9, 320, 174.6] |
| explore-pos-none | recent | [20, 666, 320, 162] | [20, 1408, 320, 232.6] |
| explore-pos-loading | cats | [20, 184, 320, 388] | [20, 239.8, 320, 985.1] |
| explore-pos-loading | chips | [20, 140, 320, 44] | [20, 187.2, 320, 52.6] |
| explore-pos-loading | field | [20, 92, 320, 48] | [20, 92, 320, 95.2] |
| explore-pos-loading | networkRow | [20, 627, 320, 62] | [20, 1345.8, 320, 122.6] |
| explore-pos-loading | posNote | [20, 530, 320, 42] | [20, 1083.7, 320, 141.3] |
| explore-pos-loading | recent | [20, 690, 320, 162] | [20, 1469.5, 320, 232.6] |
| explore-pos-failed | cats | [20, 184, 320, 382] | [20, 239.8, 320, 977.1] |
| explore-pos-failed | chips | [20, 140, 320, 44] | [20, 187.2, 320, 52.6] |
| explore-pos-failed | field | [20, 92, 320, 48] | [20, 92, 320, 95.2] |
| explore-pos-failed | networkRow | [20, 621, 320, 62] | [20, 1337.8, 320, 122.6] |
| explore-pos-failed | posNote | [20, 524, 320, 42] | [20, 1042.3, 320, 174.6] |
| explore-pos-failed | recent | [20, 684, 320, 162] | [20, 1461.5, 320, 232.6] |
| explore-pos-hidden | cats | [20, 184, 320, 364] | [20, 239.8, 320, 924.8] |
| explore-pos-hidden | chips | [20, 140, 320, 44] | [20, 187.2, 320, 52.6] |
| explore-pos-hidden | field | [20, 92, 320, 48] | [20, 92, 320, 95.2] |
| explore-pos-hidden | networkRow | [20, 603, 320, 62] | [20, 1285.5, 320, 122.6] |
| explore-pos-hidden | posNote | [20, 506, 320, 42] | [20, 1056.6, 320, 107.9] |
| explore-pos-hidden | recent | [20, 666, 320, 162] | [20, 1409.1, 320, 232.6] |
| lend-pos-none | chips | [20, 88, 320, 44] | [20, 110, 320, 52.6] |
| lend-pos-none | positions | [20, 132, 320, 848] | [20, 162.6, 320, 1733.4] |
| lend-pos-loading | chips | [20, 88, 320, 44] | [20, 110, 320, 52.6] |
| lend-pos-loading | positions | [20, 132, 320, 943] | [20, 162.6, 320, 1715.1] |
| lend-pos-failed | chips | [20, 88, 320, 44] | [20, 110, 320, 52.6] |
| lend-pos-failed | positions | [20, 132, 320, 930] | [20, 162.6, 320, 1929.9] |
| lend-pos-hidden | chips | [20, 88, 320, 44] | [20, 110, 320, 52.6] |
| lend-pos-hidden | positions | [20, 132, 320, 924] | [20, 162.6, 320, 1793.5] |
| stake-pos-none | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| stake-pos-none | positions | [20, 132, 320, 440] | [20, 140.6, 320, 864.4] |
| stake-pos-loading | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| stake-pos-loading | positions | [20, 132, 320, 547] | [20, 140.6, 320, 846.1] |
| stake-pos-failed | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| stake-pos-failed | positions | [20, 132, 320, 484] | [20, 140.6, 320, 945.7] |
| perps-pos-none | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| perps-pos-none | positions | [20, 132, 320, 564] | [20, 140.6, 320, 1109.6] |
| perps-pos-loading | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| perps-pos-loading | positions | [20, 132, 320, 639] | [20, 140.6, 320, 1116] |
| perps-pos-failed | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| perps-pos-failed | positions | [20, 132, 320, 608] | [20, 140.6, 320, 1190.9] |
| pos-compound | primary | [18, 722, 324, 46] | [18, 576.5, 324, 51.5] |
| pos-kamino | primary | [18, 722, 324, 46] | [18, 576.5, 324, 51.5] |
| pos-lido | primary | [18, 722, 324, 46] | [18, 576.5, 324, 51.5] |
| pos-hyperliquid | primary | [18, 722, 324, 46] | [18, 576.5, 324, 51.5] |
| explore-eth | cats | [20, 184, 320, 364] | [20, 239.8, 320, 931] |
| explore-eth | chips | [20, 140, 320, 44] | [20, 187.2, 320, 52.6] |
| explore-eth | field | [20, 92, 320, 48] | [20, 92, 320, 95.2] |
| explore-eth | networkRow | [20, 603, 320, 62] | [20, 1291.8, 320, 122.6] |
| explore-eth | posNote | [20, 506, 320, 42] | [20, 1062.9, 320, 107.9] |
| explore-eth | recent | [20, 666, 320, 100] | [20, 1415.4, 320, 143.3] |
| explore-sol | cats | [20, 184, 320, 352] | [20, 239.8, 320, 704.3] |
| explore-sol | chips | [20, 140, 320, 44] | [20, 187.2, 320, 52.6] |
| explore-sol | field | [20, 92, 320, 48] | [20, 92, 320, 95.2] |
| explore-sol | networkRow | [20, 591, 320, 62] | [20, 1065.1, 320, 122.6] |
| explore-sol | posNote | [20, 494, 320, 42] | [20, 836.2, 320, 107.9] |
| explore-sol | recent | [20, 654, 320, 100] | [20, 1188.7, 320, 143.3] |
| perps-eth | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| perps-eth | positions | [20, 132, 320, 396] | [20, 140.6, 320, 816] |
| perps-sol | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| perps-sol | positions | [20, 132, 320, 192] | [20, 140.6, 320, 373.9] |
| swap-eth | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| swap-eth | positions | [20, 132, 320, 46] | [20, 140.6, 320, 145.3] |
| swap-sol | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| swap-sol | positions | [20, 132, 320, 46] | [20, 140.6, 320, 145.3] |
| lend-eth | chips | [20, 88, 320, 44] | [20, 110, 320, 52.6] |
| lend-eth | positions | [20, 132, 320, 676] | [20, 162.6, 320, 1414.1] |
| lend-sol | chips | [20, 88, 320, 44] | [20, 110, 320, 52.6] |
| lend-sol | positions | [20, 132, 320, 254] | [20, 162.6, 320, 551.9] |
| stake-eth | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| stake-eth | positions | [20, 132, 320, 254] | [20, 140.6, 320, 500.3] |
| stake-sol | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| stake-sol | positions | [20, 132, 320, 192] | [20, 140.6, 320, 373.9] |
| yield-eth | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| yield-eth | positions | [20, 132, 320, 316] | [20, 140.6, 320, 652.4] |
| yield-sol | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| yield-sol | positions | [20, 132, 320, 68] | [20, 140.6, 320, 128.6] |
| restaking-eth | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| restaking-eth | positions | [20, 132, 320, 68] | [20, 140.6, 320, 128.6] |
| restaking-sol | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| bridge-eth | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| bridge-sol | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| nft-eth | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| nft-sol | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| names-eth | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| names-sol | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| dao-eth | chips | [20, 88, 320, 44] | [20, 110, 320, 52.6] |
| dao-sol | chips | [20, 88, 320, 44] | [20, 110, 320, 52.6] |
| rwa-eth | chips | [20, 88, 320, 44] | [20, 110, 320, 52.6] |
| rwa-eth | positions | [20, 132, 320, 68] | [20, 162.6, 320, 128.6] |
| rwa-sol | chips | [20, 88, 320, 44] | [20, 110, 320, 52.6] |
| more-eth | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| more-sol | chips | [20, 88, 320, 44] | [20, 88, 320, 52.6] |
| b-hyperliquid | domain | [53, 45.5, 254, 20] | [53, 44, 254, 72] |
| b-hyperliquid | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 146.6] |
| b-lighter | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| b-lighter | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| b-aster | domain | [53, 45.5, 254, 20] | [53, 44, 254, 72] |
| b-aster | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 146.6] |
| b-gmx | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| b-gmx | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| b-dydx | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| b-dydx | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| b-uniswap | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| b-uniswap | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| b-curve | domain | [53, 45.5, 254, 20] | [53, 44, 254, 72] |
| b-curve | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 146.6] |
| b-oneinch | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| b-oneinch | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| b-kyber | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| b-kyber | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| b-aave | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| b-aave | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| b-compound | domain | [53, 45.5, 254, 20] | [53, 44, 254, 72] |
| b-compound | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 146.6] |
| b-sky | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| b-sky | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| b-morpho | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| b-morpho | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| b-kamino | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| b-kamino | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| b-lido | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| b-lido | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| c-hyperliquid | domain | [53, 45.5, 254, 20] | [53, 44, 254, 72] |
| c-hyperliquid | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 146.6] |
| c-hyperliquid | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| c-hyperliquid | sheet | [0, 333, 360, 447] | [0, 40, 360, 600] |
| c-lighter | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| c-lighter | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| c-lighter | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| c-lighter | sheet | [0, 333, 360, 447] | [0, 40, 360, 600] |
| c-aster | domain | [53, 45.5, 254, 20] | [53, 44, 254, 72] |
| c-aster | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 146.6] |
| c-aster | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| c-aster | sheet | [0, 333, 360, 447] | [0, 40, 360, 600] |
| c-gmx | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| c-gmx | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| c-gmx | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| c-gmx | sheet | [0, 347, 360, 433] | [0, 40, 360, 600] |
| c-dydx | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| c-dydx | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| c-dydx | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| c-dydx | sheet | [0, 347, 360, 433] | [0, 40, 360, 600] |
| c-uniswap | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| c-uniswap | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| c-uniswap | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| c-uniswap | sheet | [0, 333, 360, 447] | [0, 40, 360, 600] |
| c-curve | domain | [53, 45.5, 254, 20] | [53, 44, 254, 72] |
| c-curve | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 146.6] |
| c-curve | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| c-curve | sheet | [0, 333, 360, 447] | [0, 40, 360, 600] |
| c-oneinch | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| c-oneinch | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| c-oneinch | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| c-oneinch | sheet | [0, 347, 360, 433] | [0, 40, 360, 600] |
| c-kyber | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| c-kyber | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| c-kyber | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| c-kyber | sheet | [0, 333, 360, 447] | [0, 40, 360, 600] |
| c-aave | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| c-aave | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| c-aave | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| c-aave | sheet | [0, 333, 360, 447] | [0, 40, 360, 600] |
| c-compound | domain | [53, 45.5, 254, 20] | [53, 44, 254, 72] |
| c-compound | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 146.6] |
| c-compound | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| c-compound | sheet | [0, 333, 360, 447] | [0, 40, 360, 600] |
| c-sky | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| c-sky | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| c-sky | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| c-sky | sheet | [0, 333, 360, 447] | [0, 40, 360, 600] |
| c-morpho | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| c-morpho | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| c-morpho | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| c-morpho | sheet | [0, 333, 360, 447] | [0, 40, 360, 600] |
| c-kamino | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| c-kamino | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| c-kamino | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| c-kamino | sheet | [0, 347, 360, 433] | [0, 40, 360, 600] |
| c-lido | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| c-lido | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| c-lido | primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| c-lido | sheet | [0, 347, 360, 433] | [0, 40, 360, 600] |
| picker-eth | accounts | [20, 611, 320, 124] | [20, 357.8, 320, 187.6] |
| picker-eth | domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| picker-eth | domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 110.6] |
| picker-eth | sheet | [0, 506, 360, 274] | [0, 227.3, 360, 412.7] |

## Screens Shown From Goldens (not redrawn)
| Screen | Variant: golden |
|---|---|
| Home | 100% day: home_light.png, 100% night: home_dark.png, 200% day: home_narrow_360_font_2_light.png, 200% night: home_narrow_360_font_2_dark.png |
| Accounts | 100% day: wallets_light.png, 100% night: wallets.png, 200% night: wallets_small_font_2.png |
| Portfolio | 100% day: portfolio_balances_light.png, 100% night: portfolio_balances.png, 200% night: portfolio_balances_font_2.png |
| Settings | 100% day: settings_light.png, 100% night: settings.png |
| App Lock | 100% day: lumio_unlock_idle.png, 100% night: lumio_unlock_idle_dark.png |
| All 55 (Networks) | 100% day: settings_networks_light.png, 100% night: settings_networks.png |
| All 17 (Data Providers) | 100% day: data_providers_light.png, 100% night: data_providers.png |
| Blockscout | 100% night: provider_working.png |
| Explore Header Search | 100% night: search_trending.png |
A variant that is not listed has no golden. The prototype shows the night golden where no day one exists.

## Every Text, by Screen (100%, light)

### Explore
Explore / Search or type a web address / All / Ethereum / Solana / Trade Perps / In Hyperliquid / +$177.50 / 2 open / Swap / Uniswap, PancakeSwap, 1inch and 12 more / Lend and Borrow / In Aave, Compound, Kamino / $17,199.10 / $4,500.00 owed / Stake / In Lido / $17,142.80 / 4.0000 stETH / More / Yield, Restaking, Bridge, NFTs, Names, Multisig and Voting, Real-World Assets / Lumio cannot read positions on 22 listed apps. Each is marked in its category list. / Each app is another company's website. A listing is not a safety check. / Network / Chains, L2s and data providers / RECENT / Clear / Jupiter / jup.ag / S / beefy.finance / Not in Lumio's list / LEARN AIRVAULT / How the Air Gap Works / 2 min read / Reading a Review on Lensly / 1 min read / Home / Accounts / Portfolio / Explore / Settings

### Network
Network / CHAINS AND L2S / All 55 / Ethereum / Layer 1 · 4 of your accounts / Base / L2 on Ethereum · ID 8453 / Solana / Layer 1 · 1 of your accounts / DATA PROVIDERS / All 17 / Blockscout / ✓ Working · EVM balances and history / mempool.space / ◆ Rate-Limited · Bitcoin

### Lend and Borrow
Lend and Borrow / All / Ethereum / Solana / Aave / Supplied 3 WETH / $12,857.10 / Borrowed 4,000 USDC / $4,000.00 / Health factor / 2.67 / Compound / Supplied 2,500 USDC / $2,500.00 / Kamino / Supplied 10 SOL / $1,842.00 / Borrowed 500 USDC / $500.00 / Loan to value / 27% / Morpho / app.morpho.org · Positions not read / Spark / app.spark.finance · No position found / Sky / app.sky.money · Formerly Maker · No position found / Jupiter Lend / jup.ag · Same site as Jupiter · Positions not read / Lista DAO / lista.org · Lista Lending · Positions not read / Fluid / fluid.io · Positions not read / Euler / app.euler.finance · Positions not read / Venus / venus.io · Positions not read / BENQI / app.benqi.fi · Avalanche · Positions not read / Save / save.finance · Formerly Solend · Positions not read / Each app is another company's website. A listing is not a safety check.

### Hold a Position: Options
Lend and Borrow / All / Ethereum / Solana / Aave / Supplied 3 WETH / $12,857.10 / Borrowed 4,000 USDC / $4,000.00 / Health factor / 2.67 / Compound / Supplied 2,500 USDC / $2,500.00 / Kamino / Supplied 10 SOL / $1,842.00 / Borrowed 500 USDC / $500.00 / Loan to value / 27% / Morpho / app.morpho.org · Positions not read / Spark / app.spark.finance · No position found / Sky / app.sky.money · Formerly Maker · No position found / Jupiter Lend / jup.ag · Same site as Jupiter · Positions not read / Lista DAO / lista.org · Lista Lending · Positions not read / Fluid / fluid.io · Positions not read / Euler / app.euler.finance · Positions not read / Venus / venus.io · Positions not read / BENQI / app.benqi.fi · Avalanche · Positions not read / Save / save.finance · Formerly Solend · Positions not read / Each app is another company's website. A listing is not a safety check. / Aave / app.aave.com · Ethereum / Open Aave / Position Details

### Your Aave Position
Aave / Aave / app.aave.com / Account / Demo 0 / Network / Ethereum / Supplied / 3 WETH / $12,857.10 / Borrowed / 4,000 USDC / $4,000.00 / Health factor / 2.67 / Read from Ethereum · Updated 2 min ago / Changes happen on app.aave.com. Signing happens on Lensly. / Open Aave

### Swap
Swap / All / Ethereum / Solana / A swap leaves no standing position. Lumio does not read open limit orders; an app can still hold one. / ETHEREUM AND EVM CHAINS / Uniswap / app.uniswap.org / PancakeSwap / pancake.xyz / 1inch / 1inch.com / CoW Swap / swap.cow.fi / Curve / www.curve.finance / Aerodrome / aerodrome.finance / Kyber / kyberswap.com / Velora / app.velora.xyz · Formerly ParaSwap / SushiSwap / www.sushi.com / QuickSwap / quickswap.exchange · Polygon / LFJ / lfj.gg · Formerly Trader Joe · Avalanche / SOLANA / Jupiter / jup.ag / Raydium / raydium.io / Orca / www.orca.so / Meteora / www.meteora.ag / Each app is another company's website. A listing is not a safety check.

### Trade Perps
Trade Perps / All / Ethereum / Solana / Hyperliquid / ETH · Long · 2.0000 ETH / +$214.30 / SOL · Short · 10 SOL / −$36.80 / Lighter / app.lighter.xyz · No position found / Aster / www.asterdex.com · Positions not read / dYdX / dydx.trade · Positions not read / GMX / app.gmx.io · No position found / Drift / app.drift.trade · Positions not read / Pacifica / app.pacifica.fi · Positions not read / Gains / gains.trade · Positions not read / Phoenix / www.phoenix.trade · Positions not read / Trading can need a scan for every order. Each app is another company's website. A listing is not a safety check.

### Stake
Stake / All / Ethereum / Solana / Lido / Staked 4.0000 stETH / $17,142.80 / ether.fi / www.ether.fi · No position found / Jito / www.jito.network · No position found / Rocket Pool / stake.rocketpool.net · No position found / Marinade / marinade.finance · No position found / Sanctum / app.sanctum.so · Positions not read / Stader Labs / www.staderlabs.com · Positions not read / Each app is another company's website. A listing is not a safety check.

### More
More / All / Ethereum / Solana / Yield / Ethena, Pendle, Convex Finance and 3 more / Restaking / Symbiotic / Bridge / Stargate, Across, LI.FI / NFTs / OpenSea, Tensor, Magic Eden / Names / ENS, SNS / Multisig and Voting / Safe, Snapshot / Real-World Assets / Ondo / Each app is another company's website. A listing is not a safety check.

### Yield
Yield / All / Ethereum / Solana / Ethena / app.ethena.fi · No position found / Pendle / app.pendle.finance · Positions not read / Convex Finance / www.convexfinance.com · Positions not read / Yearn / yearn.fi · Positions not read / Frax / frax.com · frxUSD · Positions not read / Exponent / www.exponent.finance · Positions not read / Each app is another company's website. A listing is not a safety check.

### Restaking
Restaking / All / Ethereum / Solana / Symbiotic / app.symbiotic.fi · Positions not read / Each app is another company's website. A listing is not a safety check.

### Multisig and Voting
Multisig and Voting / All / Ethereum / Solana / ETHEREUM AND EVM CHAINS / Safe / app.safe.global / Snapshot / snapshot.org / Each app is another company's website. A listing is not a safety check.

### Bridge
Bridge / All / Ethereum / Solana / ETHEREUM AND EVM CHAINS / Stargate / stargate.finance / Across / across.to / LI.FI / li.fi / Each app is another company's website. A listing is not a safety check.

### NFTs
NFTs / All / Ethereum / Solana / ETHEREUM AND EVM CHAINS / OpenSea / opensea.io / SOLANA / Tensor / www.tensor.trade / M / Magic Eden / magiceden.io / Each app is another company's website. A listing is not a safety check.

### Names
Names / All / Ethereum / Solana / ETHEREUM AND EVM CHAINS / ENS / app.ens.domains / SOLANA / SNS / www.sns.id · Solana Name Service / Each app is another company's website. A listing is not a safety check.

### Real-World Assets
Real-World Assets / All / Ethereum / Solana / Ondo / ondo.finance · No position found / Each app is another company's website. A listing is not a safety check.

### Typing a Web Address
Explore / beefy.finance / WEB ADDRESS / Open beefy.finance / Not in Lumio's list / Lumio opens secure (https) addresses only, and never sends what you type to a search engine. / Home / Accounts / Portfolio / Explore / Settings

### Typing an App's Name
Explore / uni / APPS / Uniswap / app.uniswap.org / Home / Accounts / Portfolio / Explore / Settings

### No Match
Explore / moonswap / No App Named “moonswap” / To open a site, type its full web address, such as app.symbiotic.fi. / Clear Search / Home / Accounts / Portfolio / Explore / Settings

### An http Address
Explore / http://beefy.finance / Not a Secure Address / Lumio opens secure (https) addresses only, so it does not open http://beefy.finance. / Clear Search / Home / Accounts / Portfolio / Explore / Settings

### Explore Offline
Explore / Search or type a web address / All / Ethereum / Solana / You Are Offline / Apps need a connection to open. / Trade Perps / ◆ Positions could not be read / Swap / Uniswap, PancakeSwap, 1inch and 12 more / Lend and Borrow / ◆ Positions could not be read / Stake / ◆ Positions could not be read / More / Yield, Restaking, Bridge, NFTs, Names, Multisig and Voting, Real-World Assets / Positions could not be read. Lumio cannot read positions on 22 listed apps. Each is marked in its category list. / Each app is another company's website. A listing is not a safety check. / Network / Chains, L2s and data providers / RECENT / Clear / Jupiter / jup.ag / S / beefy.finance / Not in Lumio's list / LEARN AIRVAULT / How the Air Gap Works / 2 min read / Reading a Review on Lensly / 1 min read / Home / Accounts / Portfolio / Explore / Settings

### Jupiter in Lumio's Browser
jup.ag / Solana · Not Connected / Website content / jup.ag draws this area. Lumio does not.

### Connect to jup.ag
jup.ag / Solana · Not Connected / Website content / jup.ag draws this area. Lumio does not. / Connect to jup.ag? / Account / Demo 0 Change / 4BZp / 4ci5 / rhNY / qbay / j1up / peTa / s1os / K2Q4 / b74x / 7UEN / C5Hd / Network / Solana / jup.ag can see this address and its public balances, and can ask you to sign. / Connecting alone cannot move funds. Signing happens on Lensly. / Connect / Don't Connect

### Choose the Account
jup.ag / Solana · Not Connected / Website content / jup.ag draws this area. Lumio does not. / JUP.AG · SOLANA / Which Account? / D0 / Demo 0 / 4BZp4c…C5Hd / D1 / Demo 1 / 7xKXtg…gAsU / Only accounts that can use Solana are listed.

### Sign a Swap
jup.ag / Solana · Demo 0 / Website content / jup.ag draws this area. Lumio does not. / Sign a Request from jup.ag? / Neither Lumio nor Lensly can confirm the amounts. This request can move funds from this account. / Account / Demo 0 / Network / Solana / Program Lumio does not read / JUP6 / LkbZ / bjS1 / jKKw / apdH / Ny74 / zcZ3 / tLUZ / oi5Q / NyVT / aV4 / Network Fee / 0.000005 SOL / Amounts shown on jup.ag are the site's own claim. / Lensly can show warnings and raw data instead of amounts. / Show to Lensly / Refuse

### Approve a Token
app.aave.com / Ethereum · Demo 0 / Website content / app.aave.com draws this area. Lumio does not. / Let a Contract Spend Your USDC? / Requested by app.aave.com / Unlimited. This spender can move all your USDC, now and later. / Account / Demo 0 / Network / Ethereum / Token / USDC / Amount / Unlimited Change / Spender / 0x8787 / 0Bca / 3F3f / D633 / 5C3F / 4ce8 / 392D / 6935 / 0B4f / A4E2 / Check the spender and the amount on Lensly before you approve. / Show to Lensly / Refuse

### Amount: Unlimited
app.aave.com / Ethereum · Demo 0 / Website content / app.aave.com draws this area. Lumio does not. / How Much Can It Spend? / Requested by app.aave.com · USDC / Unlimited / The contract can spend all your USDC / Set an Amount / Approve only what you plan to use / Done / Go Back

### Amount: Set by You
app.aave.com / Ethereum · Demo 0 / Website content / app.aave.com draws this area. Lumio does not. / How Much Can It Spend? / Requested by app.aave.com · USDC / Unlimited / The contract can spend all your USDC / Set an Amount / Approve only what you plan to use / 100 / USDC / Done / Go Back

### Approve a Set Amount
app.aave.com / Ethereum · Demo 0 / Website content / app.aave.com draws this area. Lumio does not. / Let a Contract Spend Your USDC? / Requested by app.aave.com / This spender can move up to 100 USDC, now and later. / Account / Demo 0 / Network / Ethereum / Token / USDC / Amount / 100 USDC Change / Spender / 0x8787 / 0Bca / 3F3f / D633 / 5C3F / 4ce8 / 392D / 6935 / 0B4f / A4E2 / Check the spender and the amount on Lensly before you approve. / Show to Lensly / Refuse

### Trading Key
app.hyperliquid.xyz / Ethereum · Demo 0 / Website content / app.hyperliquid.xyz draws this area. Lumio does not. / Allow Trading Without Lensly? / Requested by app.hyperliquid.xyz / After you sign, whoever holds this key can trade for your account without asking Lensly. Those trades can lose your funds. / Account / Demo 0 / Trading key / 0x5FbD / B231 / 5678 / afec / b367 / f032 / d93F / 642f / 6418 / 0aa3 / Lumio has not checked what else this key can do. / Check the key address on Lensly before you sign. / Show to Lensly / Refuse

### Show to Lensly
Lensly Signs / Lumio / · · ◆ · · / Lensly / Show This to Lensly / This code moves. Hold steady until Lensly shows the details. / Brightness raised while the code shows / Solana: scan back within about a minute. / Next: Scan Lensly's Reply / Cancel Request

### Scan the Reply
Lensly Signs / Point at Lensly's Reply / Lumio reads the reply on its own. There is nothing else to tap. / Lensly showed something you didn't expect? Reject it there. / Go Back

### Back on the Site
jup.ag / Solana · Demo 0 / Signature Given to jup.ag / Check the result on the site. / Website content / jup.ag draws this area. Lumio does not.

### Unlisted Site
beefy.finance / Ethereum · Not Connected / Not in Lumio's List / Lumio does not know this site. / Website content / beefy.finance draws this area. Lumio does not.

### Connect, Unlisted
beefy.finance / Ethereum · Not Connected / Not in Lumio's List / Lumio does not know this site. / Website content / beefy.finance draws this area. Lumio does not. / Connect to beefy.finance? / Lumio does not know this site. A look-alike address can ask you to sign away your funds. Check it letter by letter. / Account / Demo 0 Change / 0xf39F / d6e5 / 1aad / 88F6 / F4ce / 6aB8 / 8272 / 79cf / fFb9 / 2266 / Network / Ethereum / Connecting alone cannot move funds. Signing happens on Lensly. / Connect / Don't Connect

### No Trading Key
beefy.finance / Ethereum · Demo 0 / Not in Lumio's List / Lumio does not know this site. / Website content / beefy.finance draws this area. Lumio does not. / Trading Key Refused / From beefy.finance / beefy.finance asked to let a key trade without Lensly. Lumio does not allow that for a site that is not in its list, so it did not pass the request to Lensly. / Back to the Site

### A Long Address, Typed
Explore / app.governance-and-rewards-portal-for-long-term-holders.example-of-a-very-long-domain-name.finance / WEB ADDRESS / Open app.governance-and-rewards-portal-for-long-term-holders.example-of-a-very-long-domain-name.finance / Not in Lumio's list / Lumio opens secure (https) addresses only, and never sends what you type to a search engine. / Home / Accounts / Portfolio / Explore / Settings

### A Long Address, Connect
app.governance-and-rewards-portal-for-long-term-holders.example-of-a-very-long-domain-name.finance / Ethereum · Not Connected / Not in Lumio's List / Lumio does not know this site. / Website content / app.governance-and-rewards-portal-for-long-term-holders.example-of-a-very-long-domain-name.finance draws this area. Lumio does not. / Connect to app.governance-and-rewards-portal-for-long-term-holders.example-of-a-very-long-domain-name.finance? / Lumio does not know this site. A look-alike address can ask you to sign away your funds. Check it letter by letter. / Account / Demo 0 Change / 0xf39F / d6e5 / 1aad / 88F6 / F4ce / 6aB8 / 8272 / 79cf / fFb9 / 2266 / Network / Ethereum / Connecting alone cannot move funds. Signing happens on Lensly. / Connect / Don't Connect

### Refused Request
app.aave.com / Ethereum · Demo 0 / Website content / app.aave.com draws this area. Lumio does not. / Request Refused / From app.aave.com / app.aave.com asked for a signature on a raw hash. Lumio cannot show what a hash stands for, so it did not pass it to Lensly. / Back to app.aave.com

### Request Expired
This Request Expired / Solana accepts a transaction for about a minute. Lensly's reply came back too late, so Lumio did not give jup.ag the signature. / Start the swap again on jup.ag. Keep Lensly unlocked and close by. / Back to jup.ag

### Site Did Not Load
app.aave.com / Ethereum · Not Connected / app.aave.com Did Not Load / Check your connection, then try again. / Try Again / Close

### Leaving the Site
jup.ag / Solana · Demo 0 / Website content / jup.ag draws this area. Lumio does not. / Leave jup.ag? / This link goes to x.com, another site that is not in Lumio's list. / x.com is not connected. It has to ask before it can see your account. / Open x.com / Stay on jup.ag

### The Other Site
x.com / Ethereum · Not Connected / Not in Lumio's List / Lumio does not know this site. / Website content / x.com draws this area. Lumio does not.

### Recent Cleared
Explore / Search or type a web address / All / Ethereum / Solana / Trade Perps / In Hyperliquid / +$177.50 / 2 open / Swap / Uniswap, PancakeSwap, 1inch and 12 more / Lend and Borrow / In Aave, Compound, Kamino / $17,199.10 / $4,500.00 owed / Stake / In Lido / $17,142.80 / 4.0000 stETH / More / Yield, Restaking, Bridge, NFTs, Names, Multisig and Voting, Real-World Assets / Lumio cannot read positions on 22 listed apps. Each is marked in its category list. / Each app is another company's website. A listing is not a safety check. / Network / Chains, L2s and data providers / LEARN AIRVAULT / How the Air Gap Works / 2 min read / Reading a Review on Lensly / 1 min read / Home / Accounts / Portfolio / Explore / Settings

### Explore: No Positions
Explore / Search or type a web address / All / Ethereum / Solana / Trade Perps / Hyperliquid, Lighter, Aster and 6 more / Swap / Uniswap, PancakeSwap, 1inch and 12 more / Lend and Borrow / Aave, Spark, Sky and 10 more / Stake / Lido, ether.fi, Rocket Pool and 4 more / More / Yield, Restaking, Bridge, NFTs, Names, Multisig and Voting, Real-World Assets / No position found in the apps Lumio reads. Lumio cannot read positions on 22 listed apps. Each is marked in its category list. / Each app is another company's website. A listing is not a safety check. / Network / Chains, L2s and data providers / RECENT / Clear / Jupiter / jup.ag / S / beefy.finance / Not in Lumio's list / LEARN AIRVAULT / How the Air Gap Works / 2 min read / Reading a Review on Lensly / 1 min read / Home / Accounts / Portfolio / Explore / Settings

### Explore: Positions Loading
Explore / Search or type a web address / All / Ethereum / Solana / Trade Perps / Hyperliquid, Lighter, Aster and 6 more / Swap / Uniswap, PancakeSwap, 1inch and 12 more / Lend and Borrow / Aave, Spark, Sky and 10 more / Stake / Lido, ether.fi, Rocket Pool and 4 more / More / Yield, Restaking, Bridge, NFTs, Names, Multisig and Voting, Real-World Assets / Reading positions… Lumio cannot read positions on 22 listed apps. Each is marked in its category list. / Each app is another company's website. A listing is not a safety check. / Network / Chains, L2s and data providers / RECENT / Clear / Jupiter / jup.ag / S / beefy.finance / Not in Lumio's list / LEARN AIRVAULT / How the Air Gap Works / 2 min read / Reading a Review on Lensly / 1 min read / Home / Accounts / Portfolio / Explore / Settings

### Explore: Positions Not Read
Explore / Search or type a web address / All / Ethereum / Solana / Trade Perps / ◆ Positions could not be read / Swap / Uniswap, PancakeSwap, 1inch and 12 more / Lend and Borrow / ◆ Aave could not be read / $4,342.00 / $500.00 owed / Incomplete / Stake / ◆ Positions could not be read / More / Yield, Restaking, Bridge, NFTs, Names, Multisig and Voting, Real-World Assets / Some positions could not be read. Lumio cannot read positions on 22 listed apps. Each is marked in its category list. / Each app is another company's website. A listing is not a safety check. / Network / Chains, L2s and data providers / RECENT / Clear / Jupiter / jup.ag / S / beefy.finance / Not in Lumio's list / LEARN AIRVAULT / How the Air Gap Works / 2 min read / Reading a Review on Lensly / 1 min read / Home / Accounts / Portfolio / Explore / Settings

### Explore: Balances Hidden
Explore / Search or type a web address / All / Ethereum / Solana / Trade Perps / In Hyperliquid / •••••• / 2 open / Swap / Uniswap, PancakeSwap, 1inch and 12 more / Lend and Borrow / In Aave, Compound, Kamino / •••••• / •••••• owed / Stake / In Lido / •••••• / •••••• / More / Yield, Restaking, Bridge, NFTs, Names, Multisig and Voting, Real-World Assets / Lumio cannot read positions on 22 listed apps. Each is marked in its category list. / Each app is another company's website. A listing is not a safety check. / Network / Chains, L2s and data providers / RECENT / Clear / Jupiter / jup.ag / S / beefy.finance / Not in Lumio's list / LEARN AIRVAULT / How the Air Gap Works / 2 min read / Reading a Review on Lensly / 1 min read / Home / Accounts / Portfolio / Explore / Settings

### Lend and Borrow: No Positions
Lend and Borrow / All / Ethereum / Solana / Aave / app.aave.com · No position found / Morpho / app.morpho.org · Positions not read / Spark / app.spark.finance · No position found / Sky / app.sky.money · Formerly Maker · No position found / Kamino / kamino.com · No position found / Compound / app.compound.xyz · No position found / Jupiter Lend / jup.ag · Same site as Jupiter · Positions not read / Lista DAO / lista.org · Lista Lending · Positions not read / Fluid / fluid.io · Positions not read / Euler / app.euler.finance · Positions not read / Venus / venus.io · Positions not read / BENQI / app.benqi.fi · Avalanche · Positions not read / Save / save.finance · Formerly Solend · Positions not read / Each app is another company's website. A listing is not a safety check.

### Lend and Borrow: Positions Loading
Lend and Borrow / All / Ethereum / Solana / Reading positions… / Aave / app.aave.com / Morpho / app.morpho.org · Positions not read / Spark / app.spark.finance / Sky / app.sky.money · Formerly Maker / Kamino / kamino.com / Compound / app.compound.xyz / Jupiter Lend / jup.ag · Same site as Jupiter · Positions not read / Lista DAO / lista.org · Lista Lending · Positions not read / Fluid / fluid.io · Positions not read / Euler / app.euler.finance · Positions not read / Venus / venus.io · Positions not read / BENQI / app.benqi.fi · Avalanche · Positions not read / Save / save.finance · Formerly Solend · Positions not read / Each app is another company's website. A listing is not a safety check.

### Lend and Borrow: Positions Not Read
Lend and Borrow / All / Ethereum / Solana / Compound / Supplied 2,500 USDC / $2,500.00 / Kamino / Supplied 10 SOL / $1,842.00 / Borrowed 500 USDC / $500.00 / Loan to value / 27% / Aave / app.aave.com / ◆ Positions could not be read. / Retry / Morpho / app.morpho.org · Positions not read / Spark / app.spark.finance · No position found / Sky / app.sky.money · Formerly Maker · No position found / Jupiter Lend / jup.ag · Same site as Jupiter · Positions not read / Lista DAO / lista.org · Lista Lending · Positions not read / Fluid / fluid.io · Positions not read / Euler / app.euler.finance · Positions not read / Venus / venus.io · Positions not read / BENQI / app.benqi.fi · Avalanche · Positions not read / Save / save.finance · Formerly Solend · Positions not read / Each app is another company's website. A listing is not a safety check.

### Lend and Borrow: Balances Hidden
Lend and Borrow / All / Ethereum / Solana / Aave / Supplied / •••••• / Borrowed / •••••• / Health factor / 2.67 / Compound / Supplied / •••••• / Kamino / Supplied / •••••• / Borrowed / •••••• / Loan to value / 27% / Morpho / app.morpho.org · Positions not read / Spark / app.spark.finance · No position found / Sky / app.sky.money · Formerly Maker · No position found / Jupiter Lend / jup.ag · Same site as Jupiter · Positions not read / Lista DAO / lista.org · Lista Lending · Positions not read / Fluid / fluid.io · Positions not read / Euler / app.euler.finance · Positions not read / Venus / venus.io · Positions not read / BENQI / app.benqi.fi · Avalanche · Positions not read / Save / save.finance · Formerly Solend · Positions not read / Each app is another company's website. A listing is not a safety check.

### Stake: No Positions
Stake / All / Ethereum / Solana / Lido / stake.lido.fi · No position found / ether.fi / www.ether.fi · No position found / Jito / www.jito.network · No position found / Rocket Pool / stake.rocketpool.net · No position found / Marinade / marinade.finance · No position found / Sanctum / app.sanctum.so · Positions not read / Stader Labs / www.staderlabs.com · Positions not read / Each app is another company's website. A listing is not a safety check.

### Stake: Positions Loading
Stake / All / Ethereum / Solana / Reading positions… / Lido / stake.lido.fi / ether.fi / www.ether.fi / Jito / www.jito.network / Rocket Pool / stake.rocketpool.net / Marinade / marinade.finance / Sanctum / app.sanctum.so · Positions not read / Stader Labs / www.staderlabs.com · Positions not read / Each app is another company's website. A listing is not a safety check.

### Stake: Positions Not Read
Stake / All / Ethereum / Solana / Lido / stake.lido.fi / ◆ Positions could not be read. / Retry / ether.fi / www.ether.fi · No position found / Jito / www.jito.network · No position found / Rocket Pool / stake.rocketpool.net · No position found / Marinade / marinade.finance · No position found / Sanctum / app.sanctum.so · Positions not read / Stader Labs / www.staderlabs.com · Positions not read / Each app is another company's website. A listing is not a safety check.

### Trade Perps: No Positions
Trade Perps / All / Ethereum / Solana / Hyperliquid / app.hyperliquid.xyz · No position found / Lighter / app.lighter.xyz · No position found / Aster / www.asterdex.com · Positions not read / dYdX / dydx.trade · Positions not read / GMX / app.gmx.io · No position found / Drift / app.drift.trade · Positions not read / Pacifica / app.pacifica.fi · Positions not read / Gains / gains.trade · Positions not read / Phoenix / www.phoenix.trade · Positions not read / Trading can need a scan for every order. Each app is another company's website. A listing is not a safety check.

### Trade Perps: Positions Loading
Trade Perps / All / Ethereum / Solana / Reading positions… / Hyperliquid / app.hyperliquid.xyz / Lighter / app.lighter.xyz / Aster / www.asterdex.com · Positions not read / dYdX / dydx.trade · Positions not read / GMX / app.gmx.io / Drift / app.drift.trade · Positions not read / Pacifica / app.pacifica.fi · Positions not read / Gains / gains.trade · Positions not read / Phoenix / www.phoenix.trade · Positions not read / Trading can need a scan for every order. Each app is another company's website. A listing is not a safety check.

### Trade Perps: Positions Not Read
Trade Perps / All / Ethereum / Solana / Hyperliquid / app.hyperliquid.xyz / ◆ Positions could not be read. / Retry / Lighter / app.lighter.xyz · No position found / Aster / www.asterdex.com · Positions not read / dYdX / dydx.trade · Positions not read / GMX / app.gmx.io · No position found / Drift / app.drift.trade · Positions not read / Pacifica / app.pacifica.fi · Positions not read / Gains / gains.trade · Positions not read / Phoenix / www.phoenix.trade · Positions not read / Trading can need a scan for every order. Each app is another company's website. A listing is not a safety check.

### Your Compound Position
Compound / Compound / app.compound.xyz / Account / Demo 0 / Network / Ethereum / Supplied / 2,500 USDC / $2,500.00 / Read from Ethereum · Updated 2 min ago / Changes happen on app.compound.xyz. Signing happens on Lensly. / Open Compound

### Your Kamino Position
Kamino / Kamino / kamino.com / Account / Demo 0 / Network / Solana / Supplied / 10 SOL / $1,842.00 / Borrowed / 500 USDC / $500.00 / Loan to value / 27% / Read from Solana · Updated 2 min ago / Changes happen on kamino.com. Signing happens on Lensly. / Open Kamino

### Your Lido Position
Lido / Lido / stake.lido.fi / Account / Demo 0 / Network / Ethereum / Staked / 4.0000 stETH / $17,142.80 / Read from Ethereum · Updated 2 min ago / Changes happen on stake.lido.fi. Signing happens on Lensly. / Open Lido

### Your Hyperliquid Position
Hyperliquid / Hyperliquid / app.hyperliquid.xyz / Account / Demo 0 / Network / Ethereum / ETH · LONG / Size / 2.0000 ETH / $8,571.40 / Profit or loss / +$214.30 / Liquidation price / $3,410.00 / SOL · SHORT / Size / 10 SOL / $1,842.00 / Profit or loss / −$36.80 / Liquidation price / $231.50 / Read from Hyperliquid · Updated 2 min ago / Changes happen on app.hyperliquid.xyz. Signing happens on Lensly. / Open Hyperliquid

### Explore: Ethereum
Explore / Search or type a web address / All / Ethereum / Solana / Trade Perps / In Hyperliquid / +$177.50 / 2 open / Swap / Uniswap, PancakeSwap, 1inch and 8 more / Lend and Borrow / In Aave, Compound / $15,357.10 / $4,000.00 owed / Stake / In Lido / $17,142.80 / 4.0000 stETH / More / Yield, Restaking, Bridge, NFTs, Names, Multisig and Voting, Real-World Assets / Lumio cannot read positions on 15 listed apps. Each is marked in its category list. / Each app is another company's website. A listing is not a safety check. / Network / Chains, L2s and data providers / RECENT / Clear / S / beefy.finance / Not in Lumio's list / LEARN AIRVAULT / How the Air Gap Works / 2 min read / Reading a Review on Lensly / 1 min read / Home / Accounts / Portfolio / Explore / Settings

### Explore: Solana
Explore / Search or type a web address / All / Ethereum / Solana / Trade Perps / Drift, Phoenix, Pacifica / Swap / Jupiter, Raydium, Orca and 1 more / Lend and Borrow / In Kamino / $1,842.00 / $500.00 owed / Stake / Jito, Sanctum, Marinade / More / Yield, NFTs, Names / Lumio cannot read positions on 7 listed apps. Each is marked in its category list. / Each app is another company's website. A listing is not a safety check. / Network / Chains, L2s and data providers / RECENT / Clear / Jupiter / jup.ag / LEARN AIRVAULT / How the Air Gap Works / 2 min read / Reading a Review on Lensly / 1 min read / Home / Accounts / Portfolio / Explore / Settings

### Trade Perps: Ethereum
Trade Perps / All / Ethereum / Solana / Hyperliquid / ETH · Long · 2.0000 ETH / +$214.30 / SOL · Short · 10 SOL / −$36.80 / Lighter / app.lighter.xyz · No position found / Aster / www.asterdex.com · Positions not read / dYdX / dydx.trade · Positions not read / GMX / app.gmx.io · No position found / Gains / gains.trade · Positions not read / Trading can need a scan for every order. Each app is another company's website. A listing is not a safety check.

### Trade Perps: Solana
Trade Perps / All / Ethereum / Solana / Drift / app.drift.trade · Positions not read / Pacifica / app.pacifica.fi · Positions not read / Phoenix / www.phoenix.trade · Positions not read / Trading can need a scan for every order. Each app is another company's website. A listing is not a safety check.

### Swap: Ethereum
Swap / All / Ethereum / Solana / A swap leaves no standing position. Lumio does not read open limit orders; an app can still hold one. / ETHEREUM AND EVM CHAINS / Uniswap / app.uniswap.org / PancakeSwap / pancake.xyz / 1inch / 1inch.com / CoW Swap / swap.cow.fi / Curve / www.curve.finance / Aerodrome / aerodrome.finance / Kyber / kyberswap.com / Velora / app.velora.xyz · Formerly ParaSwap / SushiSwap / www.sushi.com / QuickSwap / quickswap.exchange · Polygon / LFJ / lfj.gg · Formerly Trader Joe · Avalanche / Each app is another company's website. A listing is not a safety check.

### Swap: Solana
Swap / All / Ethereum / Solana / A swap leaves no standing position. Lumio does not read open limit orders; an app can still hold one. / SOLANA / Jupiter / jup.ag / Raydium / raydium.io / Orca / www.orca.so / Meteora / www.meteora.ag / Each app is another company's website. A listing is not a safety check.

### Lend and Borrow: Ethereum
Lend and Borrow / All / Ethereum / Solana / Aave / Supplied 3 WETH / $12,857.10 / Borrowed 4,000 USDC / $4,000.00 / Health factor / 2.67 / Compound / Supplied 2,500 USDC / $2,500.00 / Morpho / app.morpho.org · Positions not read / Spark / app.spark.finance · No position found / Sky / app.sky.money · Formerly Maker · No position found / Lista DAO / lista.org · Lista Lending · Positions not read / Fluid / fluid.io · Positions not read / Euler / app.euler.finance · Positions not read / Venus / venus.io · Positions not read / BENQI / app.benqi.fi · Avalanche · Positions not read / Each app is another company's website. A listing is not a safety check.

### Lend and Borrow: Solana
Lend and Borrow / All / Ethereum / Solana / Kamino / Supplied 10 SOL / $1,842.00 / Borrowed 500 USDC / $500.00 / Loan to value / 27% / Jupiter Lend / jup.ag · Same site as Jupiter · Positions not read / Save / save.finance · Formerly Solend · Positions not read / Each app is another company's website. A listing is not a safety check.

### Stake: Ethereum
Stake / All / Ethereum / Solana / Lido / Staked 4.0000 stETH / $17,142.80 / ether.fi / www.ether.fi · No position found / Rocket Pool / stake.rocketpool.net · No position found / Stader Labs / www.staderlabs.com · Positions not read / Each app is another company's website. A listing is not a safety check.

### Stake: Solana
Stake / All / Ethereum / Solana / Jito / www.jito.network · No position found / Marinade / marinade.finance · No position found / Sanctum / app.sanctum.so · Positions not read / Each app is another company's website. A listing is not a safety check.

### Yield: Ethereum
Yield / All / Ethereum / Solana / Ethena / app.ethena.fi · No position found / Pendle / app.pendle.finance · Positions not read / Convex Finance / www.convexfinance.com · Positions not read / Yearn / yearn.fi · Positions not read / Frax / frax.com · frxUSD · Positions not read / Each app is another company's website. A listing is not a safety check.

### Yield: Solana
Yield / All / Ethereum / Solana / Exponent / www.exponent.finance · Positions not read / Each app is another company's website. A listing is not a safety check.

### Restaking: Ethereum
Restaking / All / Ethereum / Solana / Symbiotic / app.symbiotic.fi · Positions not read / Each app is another company's website. A listing is not a safety check.

### Restaking: Solana
Restaking / All / Ethereum / Solana / No Solana App / Lumio lists no Solana app for Restaking. To open a site, type its web address on Explore. / Show All Chains

### Bridge: Ethereum
Bridge / All / Ethereum / Solana / ETHEREUM AND EVM CHAINS / Stargate / stargate.finance / Across / across.to / LI.FI / li.fi / Each app is another company's website. A listing is not a safety check.

### Bridge: Solana
Bridge / All / Ethereum / Solana / No Solana App / Lumio lists no Solana app for Bridge. To open a site, type its web address on Explore. / Show All Chains

### NFTs: Ethereum
NFTs / All / Ethereum / Solana / ETHEREUM AND EVM CHAINS / OpenSea / opensea.io / Each app is another company's website. A listing is not a safety check.

### NFTs: Solana
NFTs / All / Ethereum / Solana / SOLANA / Tensor / www.tensor.trade / M / Magic Eden / magiceden.io / Each app is another company's website. A listing is not a safety check.

### Names: Ethereum
Names / All / Ethereum / Solana / ETHEREUM AND EVM CHAINS / ENS / app.ens.domains / Each app is another company's website. A listing is not a safety check.

### Names: Solana
Names / All / Ethereum / Solana / SOLANA / SNS / www.sns.id · Solana Name Service / Each app is another company's website. A listing is not a safety check.

### Multisig and Voting: Ethereum
Multisig and Voting / All / Ethereum / Solana / ETHEREUM AND EVM CHAINS / Safe / app.safe.global / Snapshot / snapshot.org / Each app is another company's website. A listing is not a safety check.

### Multisig and Voting: Solana
Multisig and Voting / All / Ethereum / Solana / No Solana App / Lumio lists no Solana app for Multisig and Voting. To open a site, type its web address on Explore. / Show All Chains

### Real-World Assets: Ethereum
Real-World Assets / All / Ethereum / Solana / Ondo / ondo.finance · No position found / Each app is another company's website. A listing is not a safety check.

### Real-World Assets: Solana
Real-World Assets / All / Ethereum / Solana / No Solana App / Lumio lists no Solana app for Real-World Assets. To open a site, type its web address on Explore. / Show All Chains

### More: Ethereum
More / All / Ethereum / Solana / Yield / Ethena, Pendle, Convex Finance and 2 more / Restaking / Symbiotic / Bridge / Stargate, Across, LI.FI / NFTs / OpenSea / Names / ENS / Multisig and Voting / Safe, Snapshot / Real-World Assets / Ondo / Each app is another company's website. A listing is not a safety check.

### More: Solana
More / All / Ethereum / Solana / Yield / Exponent / NFTs / Tensor, Magic Eden / Names / SNS / Each app is another company's website. A listing is not a safety check.

### Hyperliquid in the Browser
app.hyperliquid.xyz / Ethereum · Not Connected / Website content / app.hyperliquid.xyz draws this area. Lumio does not.

### Lighter in the Browser
app.lighter.xyz / Ethereum · Not Connected / Website content / app.lighter.xyz draws this area. Lumio does not.

### Aster in the Browser
www.asterdex.com / Ethereum · Not Connected / Website content / www.asterdex.com draws this area. Lumio does not.

### GMX in the Browser
app.gmx.io / Ethereum · Not Connected / Website content / app.gmx.io draws this area. Lumio does not.

### dYdX in the Browser
dydx.trade / Ethereum · Not Connected / Website content / dydx.trade draws this area. Lumio does not.

### Uniswap in the Browser
app.uniswap.org / Ethereum · Not Connected / Website content / app.uniswap.org draws this area. Lumio does not.

### Curve in the Browser
www.curve.finance / Ethereum · Not Connected / Website content / www.curve.finance draws this area. Lumio does not.

### 1inch in the Browser
1inch.com / Ethereum · Not Connected / Website content / 1inch.com draws this area. Lumio does not.

### Kyber in the Browser
kyberswap.com / Ethereum · Not Connected / Website content / kyberswap.com draws this area. Lumio does not.

### Aave in the Browser
app.aave.com / Ethereum · Not Connected / Website content / app.aave.com draws this area. Lumio does not.

### Compound in the Browser
app.compound.xyz / Ethereum · Not Connected / Website content / app.compound.xyz draws this area. Lumio does not.

### Sky in the Browser
app.sky.money / Ethereum · Not Connected / Website content / app.sky.money draws this area. Lumio does not.

### Morpho in the Browser
app.morpho.org / Ethereum · Not Connected / Website content / app.morpho.org draws this area. Lumio does not.

### Kamino in the Browser
kamino.com / Solana · Not Connected / Website content / kamino.com draws this area. Lumio does not.

### Lido in the Browser
stake.lido.fi / Ethereum · Not Connected / Website content / stake.lido.fi draws this area. Lumio does not.

### Connect to app.hyperliquid.xyz
app.hyperliquid.xyz / Ethereum · Not Connected / Website content / app.hyperliquid.xyz draws this area. Lumio does not. / Connect to app.hyperliquid.xyz? / Account / Demo 0 Change / 0xf39F / d6e5 / 1aad / 88F6 / F4ce / 6aB8 / 8272 / 79cf / fFb9 / 2266 / Network / Ethereum / app.hyperliquid.xyz can see this address and its public balances, and can ask you to sign. / Connecting alone cannot move funds. Signing happens on Lensly. / Connect / Don't Connect

### Connect to app.lighter.xyz
app.lighter.xyz / Ethereum · Not Connected / Website content / app.lighter.xyz draws this area. Lumio does not. / Connect to app.lighter.xyz? / Account / Demo 0 Change / 0xf39F / d6e5 / 1aad / 88F6 / F4ce / 6aB8 / 8272 / 79cf / fFb9 / 2266 / Network / Ethereum / app.lighter.xyz can see this address and its public balances, and can ask you to sign. / Connecting alone cannot move funds. Signing happens on Lensly. / Connect / Don't Connect

### Connect to www.asterdex.com
www.asterdex.com / Ethereum · Not Connected / Website content / www.asterdex.com draws this area. Lumio does not. / Connect to www.asterdex.com? / Account / Demo 0 Change / 0xf39F / d6e5 / 1aad / 88F6 / F4ce / 6aB8 / 8272 / 79cf / fFb9 / 2266 / Network / Ethereum / www.asterdex.com can see this address and its public balances, and can ask you to sign. / Connecting alone cannot move funds. Signing happens on Lensly. / Connect / Don't Connect

### Connect to app.gmx.io
app.gmx.io / Ethereum · Not Connected / Website content / app.gmx.io draws this area. Lumio does not. / Connect to app.gmx.io? / Account / Demo 0 Change / 0xf39F / d6e5 / 1aad / 88F6 / F4ce / 6aB8 / 8272 / 79cf / fFb9 / 2266 / Network / Ethereum / app.gmx.io can see this address and its public balances, and can ask you to sign. / Connecting alone cannot move funds. Signing happens on Lensly. / Connect / Don't Connect

### Connect to dydx.trade
dydx.trade / Ethereum · Not Connected / Website content / dydx.trade draws this area. Lumio does not. / Connect to dydx.trade? / Account / Demo 0 Change / 0xf39F / d6e5 / 1aad / 88F6 / F4ce / 6aB8 / 8272 / 79cf / fFb9 / 2266 / Network / Ethereum / dydx.trade can see this address and its public balances, and can ask you to sign. / Connecting alone cannot move funds. Signing happens on Lensly. / Connect / Don't Connect

### Connect to app.uniswap.org
app.uniswap.org / Ethereum · Not Connected / Website content / app.uniswap.org draws this area. Lumio does not. / Connect to app.uniswap.org? / Account / Demo 0 Change / 0xf39F / d6e5 / 1aad / 88F6 / F4ce / 6aB8 / 8272 / 79cf / fFb9 / 2266 / Network / Ethereum / app.uniswap.org can see this address and its public balances, and can ask you to sign. / Connecting alone cannot move funds. Signing happens on Lensly. / Connect / Don't Connect

### Connect to www.curve.finance
www.curve.finance / Ethereum · Not Connected / Website content / www.curve.finance draws this area. Lumio does not. / Connect to www.curve.finance? / Account / Demo 0 Change / 0xf39F / d6e5 / 1aad / 88F6 / F4ce / 6aB8 / 8272 / 79cf / fFb9 / 2266 / Network / Ethereum / www.curve.finance can see this address and its public balances, and can ask you to sign. / Connecting alone cannot move funds. Signing happens on Lensly. / Connect / Don't Connect

### Connect to 1inch.com
1inch.com / Ethereum · Not Connected / Website content / 1inch.com draws this area. Lumio does not. / Connect to 1inch.com? / Account / Demo 0 Change / 0xf39F / d6e5 / 1aad / 88F6 / F4ce / 6aB8 / 8272 / 79cf / fFb9 / 2266 / Network / Ethereum / 1inch.com can see this address and its public balances, and can ask you to sign. / Connecting alone cannot move funds. Signing happens on Lensly. / Connect / Don't Connect

### Connect to kyberswap.com
kyberswap.com / Ethereum · Not Connected / Website content / kyberswap.com draws this area. Lumio does not. / Connect to kyberswap.com? / Account / Demo 0 Change / 0xf39F / d6e5 / 1aad / 88F6 / F4ce / 6aB8 / 8272 / 79cf / fFb9 / 2266 / Network / Ethereum / kyberswap.com can see this address and its public balances, and can ask you to sign. / Connecting alone cannot move funds. Signing happens on Lensly. / Connect / Don't Connect

### Connect to app.aave.com
app.aave.com / Ethereum · Not Connected / Website content / app.aave.com draws this area. Lumio does not. / Connect to app.aave.com? / Account / Demo 0 Change / 0xf39F / d6e5 / 1aad / 88F6 / F4ce / 6aB8 / 8272 / 79cf / fFb9 / 2266 / Network / Ethereum / app.aave.com can see this address and its public balances, and can ask you to sign. / Connecting alone cannot move funds. Signing happens on Lensly. / Connect / Don't Connect

### Connect to app.compound.xyz
app.compound.xyz / Ethereum · Not Connected / Website content / app.compound.xyz draws this area. Lumio does not. / Connect to app.compound.xyz? / Account / Demo 0 Change / 0xf39F / d6e5 / 1aad / 88F6 / F4ce / 6aB8 / 8272 / 79cf / fFb9 / 2266 / Network / Ethereum / app.compound.xyz can see this address and its public balances, and can ask you to sign. / Connecting alone cannot move funds. Signing happens on Lensly. / Connect / Don't Connect

### Connect to app.sky.money
app.sky.money / Ethereum · Not Connected / Website content / app.sky.money draws this area. Lumio does not. / Connect to app.sky.money? / Account / Demo 0 Change / 0xf39F / d6e5 / 1aad / 88F6 / F4ce / 6aB8 / 8272 / 79cf / fFb9 / 2266 / Network / Ethereum / app.sky.money can see this address and its public balances, and can ask you to sign. / Connecting alone cannot move funds. Signing happens on Lensly. / Connect / Don't Connect

### Connect to app.morpho.org
app.morpho.org / Ethereum · Not Connected / Website content / app.morpho.org draws this area. Lumio does not. / Connect to app.morpho.org? / Account / Demo 0 Change / 0xf39F / d6e5 / 1aad / 88F6 / F4ce / 6aB8 / 8272 / 79cf / fFb9 / 2266 / Network / Ethereum / app.morpho.org can see this address and its public balances, and can ask you to sign. / Connecting alone cannot move funds. Signing happens on Lensly. / Connect / Don't Connect

### Connect to kamino.com
kamino.com / Solana · Not Connected / Website content / kamino.com draws this area. Lumio does not. / Connect to kamino.com? / Account / Demo 0 Change / 4BZp / 4ci5 / rhNY / qbay / j1up / peTa / s1os / K2Q4 / b74x / 7UEN / C5Hd / Network / Solana / kamino.com can see this address and its public balances, and can ask you to sign. / Connecting alone cannot move funds. Signing happens on Lensly. / Connect / Don't Connect

### Connect to stake.lido.fi
stake.lido.fi / Ethereum · Not Connected / Website content / stake.lido.fi draws this area. Lumio does not. / Connect to stake.lido.fi? / Account / Demo 0 Change / 0xf39F / d6e5 / 1aad / 88F6 / F4ce / 6aB8 / 8272 / 79cf / fFb9 / 2266 / Network / Ethereum / stake.lido.fi can see this address and its public balances, and can ask you to sign. / Connecting alone cannot move funds. Signing happens on Lensly. / Connect / Don't Connect

### Choose the Account: Ethereum
app.aave.com / Ethereum · Not Connected / Website content / app.aave.com draws this area. Lumio does not. / APP.AAVE.COM · ETHEREUM / Which Account? / D0 / Demo 0 / 0xf39F…2266 / D1 / Demo 1 / 0x7099…79C8 / Only accounts that can use Ethereum are listed.

### mempool.space
mempool.space / mempool.space / ◆ Rate-Limited · explorer / Works without an API Key / Website / mempool.space ↗ / Used For / Balances, history, fees, sending / Limits / Shared public limit / Use mempool.space / A provider that is off is skipped

### How the Air Gap Works
How the Air Gap Works / 2 min read / AirVault keeps your private keys on a phone that never goes online. That phone runs Lensly. Lumio, the app you are in now, runs on your everyday phone and does everything that needs the internet: it looks up your balances and prices, builds each payment and sends it. / The two phones never connect to each other. They pass information as QR codes: one phone shows a code on its screen, and the other reads it with its camera. This gap is why nothing on the internet can reach your keys. / A payment makes one round trip. Lumio builds the payment and shows it as QR codes. Lensly scans them and shows you a review. When you approve, Lensly signs the payment and shows the signed result as QR codes. Lumio scans them and sends the payment to the network. / Lumio never holds a private key, so it cannot move your money on its own. Lensly asks Android for no network access at all, so a payment can only leave it as a code that you choose to show. / The gap only protects you while the Lensly phone stays offline. Keep it off Wi-Fi and mobile data, and install Lensly only from a release that you have checked.

### Reading a Review on Lensly
Reading a Review on Lensly / 1 min read / Before Lensly signs anything it shows you a review. The review lists what the payment will do, and you decide whether it matches what you meant. Lensly signs only when you hold the Hold to Sign button, and Reject ends the request without signing. / Read the address that will receive the money first. Lensly shows the full address, so compare it with the address you meant, not only its first and last characters. Lensly also tells you when an address is new to you, when it matches a saved name in your Address Book, and when it looks very much like an address you saved. / Then read the network and the amount. Check that the network is the one you intended, because the same address can exist on several networks, and that the amount and the fee are what you expect. / If anything in the review looks wrong, or you do not understand a line, reject the request. Nothing is signed, and you can start again from Lumio. When Lensly cannot read or understand a request, it refuses it, tells you why, and signs nothing.

## Apps and Domains (62, all candidates until they pass the automated app tests)
| App | Category | Domain | Chain |
|---|---|---|---|
| Hyperliquid | Trade Perps | app.hyperliquid.xyz | Ethereum |
| Lighter | Trade Perps | app.lighter.xyz | Ethereum |
| Aster | Trade Perps | www.asterdex.com | Ethereum |
| GMX | Trade Perps | app.gmx.io | Ethereum |
| dYdX | Trade Perps | dydx.trade | Ethereum |
| Gains | Trade Perps | gains.trade | Ethereum |
| Drift | Trade Perps | app.drift.trade | Solana |
| Phoenix | Trade Perps | www.phoenix.trade | Solana |
| Pacifica | Trade Perps | app.pacifica.fi | Solana |
| Uniswap | Swap | app.uniswap.org | Ethereum |
| PancakeSwap | Swap | pancake.xyz | Ethereum |
| 1inch | Swap | 1inch.com | Ethereum |
| CoW Swap | Swap | swap.cow.fi | Ethereum |
| Curve | Swap | www.curve.finance | Ethereum |
| Aerodrome | Swap | aerodrome.finance | Ethereum |
| Kyber | Swap | kyberswap.com | Ethereum |
| Velora | Swap | app.velora.xyz | Ethereum |
| SushiSwap | Swap | www.sushi.com | Ethereum |
| QuickSwap | Swap | quickswap.exchange | Polygon |
| LFJ | Swap | lfj.gg | Avalanche |
| Jupiter | Swap | jup.ag | Solana |
| Raydium | Swap | raydium.io | Solana |
| Orca | Swap | www.orca.so | Solana |
| Meteora | Swap | www.meteora.ag | Solana |
| Aave | Lend and Borrow | app.aave.com | Ethereum |
| Spark | Lend and Borrow | app.spark.finance | Ethereum |
| Sky | Lend and Borrow | app.sky.money | Ethereum |
| Morpho | Lend and Borrow | app.morpho.org | Ethereum |
| Compound | Lend and Borrow | app.compound.xyz | Ethereum |
| Lista DAO | Lend and Borrow | lista.org | Ethereum |
| Fluid | Lend and Borrow | fluid.io | Ethereum |
| Venus | Lend and Borrow | venus.io | Ethereum |
| Euler | Lend and Borrow | app.euler.finance | Ethereum |
| BENQI | Lend and Borrow | app.benqi.fi | Avalanche |
| Kamino | Lend and Borrow | kamino.com | Solana |
| Jupiter Lend | Lend and Borrow | jup.ag | Solana |
| Save | Lend and Borrow | save.finance | Solana |
| Lido | Stake | stake.lido.fi | Ethereum |
| ether.fi | Stake | www.ether.fi | Ethereum |
| Rocket Pool | Stake | stake.rocketpool.net | Ethereum |
| Stader Labs | Stake | www.staderlabs.com | Ethereum |
| Jito | Stake | www.jito.network | Solana |
| Sanctum | Stake | app.sanctum.so | Solana |
| Marinade | Stake | marinade.finance | Solana |
| Ethena | Yield | app.ethena.fi | Ethereum |
| Pendle | Yield | app.pendle.finance | Ethereum |
| Convex Finance | Yield | www.convexfinance.com | Ethereum |
| Yearn | Yield | yearn.fi | Ethereum |
| Frax | Yield | frax.com | Ethereum |
| Exponent | Yield | www.exponent.finance | Solana |
| Symbiotic | Restaking | app.symbiotic.fi | Ethereum |
| Stargate | Bridge | stargate.finance | Ethereum |
| Across | Bridge | across.to | Ethereum |
| LI.FI | Bridge | li.fi | Ethereum |
| OpenSea | NFTs | opensea.io | Ethereum |
| Tensor | NFTs | www.tensor.trade | Solana |
| Magic Eden | NFTs | magiceden.io | Solana |
| ENS | Names | app.ens.domains | Ethereum |
| SNS | Names | www.sns.id | Solana |
| Safe | Multisig and Voting | app.safe.global | Ethereum |
| Snapshot | Multisig and Voting | snapshot.org | Ethereum |
| Ondo | Real-World Assets | ondo.finance | Ethereum |

## Not Listed
- Polymarket: polymarket.com did not answer in 30 s. Without it there is no Predictions category.
- EigenCloud (EigenLayer): app.eigenlayer.xyz answered with an error (500), and eigencloud.xyz now presents AI compute, not restaking.
- Balancer: balancer.fi says it is winding down and its pools are withdrawal only.
- Paradex, Extended, edgeX, JustLend: Built on a chain that Lensly does not sign for, or not confirmed to work from one it does (Starknet, Tron, own chain).
- Kelp DAO, Renzo, Centrifuge, Backed, Limitless, predict.fun, Mayan, deBridge, Deflex, AlgoFi, DorkFi: The research says they do not earn a place on a phone.
- Tinyman, Pact, Vestige, Folks Finance, NF Domains: Lensly signs only Algorand payments and asset transfers, so their main actions cannot be signed.
- BULK, Maple, BlazeStake, Blur, Wormhole, THORChain, Unstoppable Domains: Less used, or not for this audience; not added. Any of them can still be opened by typing its address.

## Addresses That Forward
- PancakeSwap: pancakeswap.finance forwards to pancake.xyz, its current name; pancake.xyz is listed.
- Spark: app.spark.fi forwards to app.spark.finance; the latter is listed.

## Logo Sources (saved in logos/)
- jupiter: https://jup.ag/favicon.svg
- aave: https://aave.com/favicon.png
- lumio_mark_*: repo lumio/src/main/res/drawable-nodpi
- compound: https://framerusercontent.com/images/x8ucYPoXUJ7RBzf3cRaPV1rnhc.png
- sky: https://cdn.prod.website-files.com/69a087b704bd54891a523a0f/69b4979474d803500cff8206_webclip%20(1).png
- morpho: https://morpho.org/favicon.ico
- kamino: https://kamino.com/apple-touch-icon.png
- hyper: https://app.hyperliquid.xyz/apple-touch-icon.png
- lighter: https://lighter.xyz/media/apple-touch-icon.png
- aster: https://static.asterdexstatic.com/cloud-futures/static/images/aster/apple-touch-icon.png
- gmx: https://gmx.io/favicon/apple-icon-180x180.png
- dydx: https://dydx.trade/favicon.svg
- uniswap: https://cdn.app.uniswap.org/images/512x512_App_Icon.png
- curve: https://www.curve.finance/apple-touch-icon.png
- oneinch: https://1inch.com/favicon/apple-touch-icon.png
- kyber: https://kyberswap.com/favicon.png?version=v1
- lido: https://stake.lido.fi/apple-touch-icon.png
- drift: https://app.drift.trade/apple-touch-icon.png
- phoenix: https://www.phoenix.trade/apple-touch-icon.png
- pacifica: https://app.pacifica.fi/imgs/icon-192x192.png
- gains: https://gains.trade/logo180.png
- spark: https://app.spark.finance/apple-touch-icon.png
- fluid: https://fluid.io/icons/apple-touch-icon.png
- euler: https://app.euler.finance/favicons/favicon.ico
- venus: https://venus.io/180x180.png
- save: https://d22m18a7q7pf6d.cloudfront.net/apple-touch-icon.png
- pancake: https://pancake.xyz/logo.png
- sushi: https://www.sushi.com/apple-touch-icon.png?v=1
- aerodrome: https://aerodrome.finance/images/AERO/apple-touch-icon.png
- cow: https://swap.cow.fi/apple-touch-icon.png
- velora: https://app.velora.xyz/app/favicon.svg
- raydium: https://raydium.io/favicon.ico
- orca: https://www.orca.so/images/favicon.png
- meteora: https://www.meteora.ag/apple/apple-icon-57x57.png
- rocket: https://stake.rocketpool.net/favicon-180x180.png
- marinade: https://marinade.finance/favicon.ico
- sanctum: https://app.sanctum.so/apple-icon.png?apple-icon.052brioepxmiw.png
- pendle: https://app.pendle.finance/favicon.ico
- ethena: https://app.ethena.fi/shared/apple-touch-icon.png
- yearn: https://yearn.fi/favicons/apple-icon-180x180.png
- stargate: https://stargate.finance/static/favicons/favicon-light.svg
- across: https://across.to/logo-small.png
- opensea: https://opensea.io/favicon.ico
- tensor: https://www.tensor.trade/favicons/favicon.ico
- ens: https://app.ens.domains/apple-icon-180x180.png
- sns: https://www.sns.id/favicon.png
- ondo: https://ondo.finance/icon.svg?8db0fc230e9baadd
- etherfi: https://www.ether.fi/images/favicon/apple-touch-icon-167x167.png
- jito: https://www.jito.network/logos/jto.ico
- lista: https://static.lista.org/lista-static/favicon/lista_favicon_32x32.ico
- benqi: https://app.benqi.fi/images/favicon.svg
- quickswap: https://quickswap.exchange/logo_circle.png
- symbiotic: https://app.symbiotic.fi/apple-touch-icon.png
- convex: https://www.convexfinance.com/apple-icon.png?9ae78f81138c2dd2
- frax: https://frax.com/favicon.ico
- stader: https://www.staderlabs.com/favicon-32x32.png
- exponent: https://framerusercontent.com/images/KTv3tF9rGHD6067qSPlDRAuLk.svg
- safe: https://app.safe.global/favicons/apple-touch-icon.png
- snapshot: https://snapshot.org/favicon.svg
- lifi: https://framerusercontent.com/images/qaMImANIDMfsz5uKFRTTXjZ1g4c.png
- avax: https://www.avalanche.com/touchicon.svg
- polygon: https://polygon.technology/apple-touch-icon.png
- lfj: https://lfj.gg/images/384x384_App_Icon.png

## Sign, Connection and Failure States (approved 2026-12-14)
Drawn in review.html (top section) and prototype.html. Nothing is built.

### Checked Against the Code (read only, master 1d689a8b7)
| Fact | Where | Released Lensly |
|---|---|---|
| A Solana message is read only as an off-chain message that names the account as first signer | chains/solana/signer SolanaRequestReview.kt, messageRefusal and messageToSign | parser present at tag lensly-v1.0.0 |
| A Solana transaction is refused when a transfer, approval, authority change, close or nonce withdrawal names a lookup-table account; other lookup-table transactions are shown with a warning | same file, transactionRefusal and valueRecipients | refusal present at lensly-v1.0.0 |

The released tags between the first and the last were not read line by line. No request was sent to a real Lensly.

### Decisions
Decision (2026-12-14):
- Connected sites: They are listed and removed from a Connected Sites row in Settings, after Token Approvals.
- Network switch: Lumio asks each time a site asks for another network it has. A network Lumio does not have is never added from a site.
- Several Solana transactions: Signed one by one; the site gets nothing until all are signed. Built before the timing on real phones; until that timing shows that two fit Solana's limit, a request with more than one is refused.
### Rules for These Sheets
- Built from what Lumio receives, never from page text. Lumio runs the same request checks Lensly runs (lumio depends on shared/, which exposes the signer modules) and shows a refusal before any code is drawn. It changes nothing in shared/ or chains/*/signer.
- Show to Lensly leads to the approved Show This to Lensly and scan pages. Refuse or Refuse All returns the standard "user rejected" error to the site and closes the sheet; Back does not open it again.
- A refusal sheet sends nothing to Lensly. "Back to <host>" closes it and the site gets an error.
- Lensly can also refuse by its own settings (Unknown Contract Calls: Refuse). Lumio then receives no reply: Go Back and Cancel Request on the approved pages stay the way out.
- Warnings come first, are read first by TalkBack, and stack with 2 dp between them. At 200% the footer note moves to the end of the scrolling body.

### Parts
| Part | Size and type | Colour |
|---|---|---|
| Message box | radius 14, padding 12 x 14, small role, 6 dp above; the text exactly as sent, line breaks kept, wraps anywhere | raised |
| Data block | address role, wraps anywhere, the whole data; label "Data · <n> bytes" | ink2 |
| Transaction block | padding 11 v, hairline below; eyebrow "Transaction <n> of <m>", rowTitle, caption lines, address | ink, ink2 |
| Count on Show This to Lensly | eyebrow, centred, 6 dp above, over the title | ink2 |
| Outcome page | the approved Request Expired layout: 66 dp disc, titleXL, body, primary and text action | as approved |
| Settings row | ClearAirRow with the globe glyph 20 in a 36 disc, after Token Approvals | as other rows |

### Texts of States Without Their Own Frame
| State | Text |
|---|---|
| Message, typed data or permit handed back | approved strip: "Signature Given to <host>" / "Check the result on the site." |
| Several signatures handed back | "Signatures Given to <host>" / "Check the result on the site." |
| Second code of a batch | "Transaction 2 of 2" over "Show This to Lensly" |
| Plain send on another network | "This sends your <coin> to the address below. A sent amount cannot be taken back." |
| Site asked for a number, amount below it | "<host> asked for <amount> <token>. With a lower amount, the next step on the site can fail." (permit: "..., the site can refuse the signature, or the next step can fail.") |
| Unread program in no item of a Solana batch | the first warning is left out; the time warning stays |
| Settings row count | "No site is connected" / "1 site can ask you to sign" / "<n> sites can ask you to sign" |
| Earlier figure of another app | "<App>: as of <time>" (Explore), "Not read again. As of <time>." (row), "<App> could not be read again. These figures are as of <time>." (detail) |
| Time of an earlier figure | 14:05 on the same day, else 25 Nov (PortfolioFormat.lastKnown) |

### Order and Data
- Connected Sites lists the newest connection first. Disconnect removes the permission of that origin for the current wallet; it does not revoke approvals.
- Connected sites need their own child issue; a new table needs a Room migration and a migration test.

### Screens (100%, light; sizes in dp: x, y, width, height)

#### Transactions

##### Sign a Transaction (tx)
When: A contract call that the shared reader reads (the reader of Lensly's review, called through shared/): function name, token and amount, other address parameters, contract, fee. Every contract call carries this warning.
Text: app.aave.com / Ethereum · Demo 0 / Website content / app.aave.com draws this area. Lumio does not. / Sign a Request from app.aave.com? / Lumio cannot check what this contract does with your funds. They can be lost. / Account / Demo 0 / Network / Ethereum / Call / supply / Token / USDC / Amount / 100 USDC / On behalf of / 0xf39F / d6e5 / 1aad / 88F6 / F4ce / 6aB8 / 8272 / 79cf / fFb9 / 2266 / Contract / 0x8787 / 0Bca / 3F3f / D633 / 5C3F / 4ce8 / 392D / 6935 / 0B4f / A4E2 / Network Fee / 0.00021 ETH / These come from the transaction itself, not from the page. / Check the contract and the amount on Lensly before you sign. / Show to Lensly / Refuse

| Element | 100% | 200% |
|---|---|---|
| domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| sheet | [0, 64, 360, 716] | [0, 40, 360, 600] |
| warn | [20, 152, 320, 40] | [20, 205.5, 320, 107.9] |

##### Sign a Send (txsend)
When: A transaction with no call data: the coin and the address. The warning and the amount name the network's coin.
Text: app.aave.com / Ethereum · Demo 0 / Website content / app.aave.com draws this area. Lumio does not. / Sign a Request from app.aave.com? / This sends your ETH to the address below. A sent amount cannot be taken back. / Account / Demo 0 / Network / Ethereum / Amount / 0.1 ETH / To / 0x7099 / 7970 / C518 / 12dc / 3A01 / 0C7d / 01b5 / 0e0d / 17dc / 79C8 / Network Fee / 0.00004 ETH / These come from the transaction itself, not from the page. / Check the address and the amount on Lensly before you sign. / Show to Lensly / Refuse

| Element | 100% | 200% |
|---|---|---|
| domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| sheet | [0, 224, 360, 556] | [0, 40, 360, 600] |
| warn | [20, 312, 320, 40] | [20, 205.5, 320, 142.5] |

##### A Call Lumio Cannot Read (txraw)
When: A call the reader does not read. The data is shown whole with its size, and the body scrolls. It goes to Lensly, which shows it under a warning or refuses it, by its setting.
Text: app.uniswap.org / Ethereum · Demo 0 / Website content / app.uniswap.org draws this area. Lumio does not. / Sign a Request from app.uniswap.org? / Lumio cannot read this request, so it cannot say what it does. It can move your funds. / Account / Demo 0 / Network / Ethereum / Sends / 0 ETH / Contract / 0x66a9 / 893c / C07D / 91D9 / 5644 / AEDD / 05D0 / 3f95 / e1dB / A8Af / Data · 228 bytes / 0x3593564c000000000000000000000000000000000000000000000000000000000000006000000000000000000000000000000000000000000000000000000000000000a0000000000000000000000000000000000000000000000000000000006b1fc52800000000000000000000000000000000000000000000000000000000000000010b0000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000200000000000000000000000000000000000000000000000000000000005f5e100 / Network Fee / 0.00048 ETH / Lensly refuses a call it cannot read if its Unknown Contract Calls setting is Refuse. / Check the contract on Lensly before you sign. / Show to Lensly / Refuse

| Element | 100% | 200% |
|---|---|---|
| domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| sheet | [0, 64, 360, 716] | [0, 40, 360, 600] |
| warn | [20, 152, 320, 40] | [20, 205.5, 320, 142.5] |

#### Messages and Typed Data

##### Sign a Message (msg)
When: personal_sign with printable text, shown exactly as sent; a sign-in message is this case. No Network row: the signature is not tied to one network.
Text: app.uniswap.org / Ethereum · Demo 0 / Website content / app.uniswap.org draws this area. Lumio does not. / Sign a Message from app.uniswap.org? / A signature proves you hold this account, and a site can use it to act for you. Sign only a message from a site you trust. / Account / Demo 0 / Message / app.uniswap.org wants you to sign in with your Ethereum account: / 0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266 / Sign in to Uniswap. / URI: https://app.uniswap.org / Version: 1 / Chain ID: 1 / Nonce: 8Hc2kQ7pLm / Issued At: 2026-12-14T09:12:00Z / Signing sends no transaction. A signed message is not tied to one network. / Read the message on Lensly before you sign. / Show to Lensly / Refuse

| Element | 100% | 200% |
|---|---|---|
| domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| message | [20, 358, 320, 222] | [20, 540.4, 320, 543.4] |
| primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| sheet | [0, 130, 360, 650] | [0, 40, 360, 600] |
| warn | [20, 218, 320, 58] | [20, 248, 320, 177.1] |

##### A Message That Is Not Text (msghex)
When: Bytes that are not printable text show as hex under the first warning. A 32-byte message also gets the second warning, readable or not.
Text: app.uniswap.org / Ethereum · Demo 0 / Website content / app.uniswap.org draws this area. Lumio does not. / Sign a Message from app.uniswap.org? / This message is not readable text, so Lumio cannot say what signing it allows. / This message is 32 bytes long, so it may be a hash. A contract such as a Safe can accept its signature as approval of a transaction Lumio cannot show. / Account / Demo 0 / Message · 32 bytes / 0x9c22ff5f21f0b81b113e63f7db6da94fedef11b2119b4088b89664fb9a3cb658 / Signing sends no transaction. A signed message is not tied to one network. / Read the message on Lensly before you sign. / Show to Lensly / Refuse

| Element | 100% | 200% |
|---|---|---|
| domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| sheet | [0, 276, 360, 504] | [0, 40, 360, 600] |
| warn | [20, 364, 320, 40] | [20, 248, 320, 142.5] |
| warn2 | [20, 404, 320, 60] | [20, 390.5, 320, 213.8] |

##### Sign Typed Data (order)
When: Typed data that is neither an approval nor a trading key: the signing domain, the verifying contract and every field, names and values as signed.
Text: swap.cow.fi / Ethereum · Demo 0 / Website content / swap.cow.fi draws this area. Lumio does not. / Sign a Request from swap.cow.fi? / Lumio cannot check what this signature allows. It can be used later, with no further request to you. / Account / Demo 0 / Network / Ethereum / Signing for / Gnosis Protocol v2 / Verifying contract / 0x9008 / D19f / 58AA / bD9e / D0D6 / 0971 / 565A / A851 / 0560 / ab41 / ORDER / sellToken / 0xA0b8 / 6991 / c621 / 8b36 / c1d1 / 9D4a / 2e9E / b0cE / 3606 / eB48 / buyToken / 0xC02a / aA39 / b223 / FE8D / 0A0e / 5C4F / 27eA / D908 / 3C75 / 6Cc2 / receiver / 0xf39F / d6e5 / 1aad / 88F6 / F4ce / 6aB8 / 8272 / 79cf / fFb9 / 2266 / sellAmount / 100000000 / buyAmount / 27100000000000000 / validTo / 1797244200 / appData / 0xb48d38f93eaa084033fc5970bf96e559c33c4cdc07d889ab00b4d63f9590739d / feeAmount / 0 / kind / sell / partiallyFillable / false / sellTokenBalance / erc20 / buyTokenBalance / erc20 / Values are shown as they are signed. Token amounts are in the token's smallest unit. / Check the fields on Lensly before you sign. / Show to Lensly / Refuse

| Element | 100% | 200% |
|---|---|---|
| domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| sheet | [0, 64, 360, 716] | [0, 40, 360, 600] |
| warn | [20, 152, 320, 40] | [20, 205.5, 320, 142.5] |

#### Permits and Lower Amounts

##### Sign a Permit (permit)
When: A recognised permit: the approval sheet with a Use By row. Change opens the approved amount sheet.
Text: app.aave.com / Ethereum · Demo 0 / Website content / app.aave.com draws this area. Lumio does not. / Let a Contract Spend Your USDC? / Requested by app.aave.com / Unlimited. This spender can move all your USDC, now and later. / Account / Demo 0 / Network / Ethereum / Token / USDC / Amount / Unlimited Change / Use By / 14 Dec 2026, 15:02 / Spender / 0x8787 / 0Bca / 3F3f / D633 / 5C3F / 4ce8 / 392D / 6935 / 0B4f / A4E2 / Signing sends no transaction. The signature can be used until the Use By time, and what it allows can last longer. / Check the spender and the amount on Lensly before you approve. / Show to Lensly / Refuse

| Element | 100% | 200% |
|---|---|---|
| amountRow | [20, 402, 320, 45] | [20, 560.9, 320, 99.2] |
| domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| sheet | [0, 121, 360, 659] | [0, 40, 360, 600] |
| warn | [20, 226, 320, 40] | [20, 272.1, 320, 107.9] |

##### Approve Less Than Asked (approveless)
When: The chosen amount is below what the site asked for. Unlimited stays the default when the site asks for it.
Text: app.aave.com / Ethereum · Demo 0 / Website content / app.aave.com draws this area. Lumio does not. / Let a Contract Spend Your USDC? / Requested by app.aave.com / This spender can move up to 100 USDC, now and later. / app.aave.com asked for Unlimited. With a lower amount, the next step on the site can fail. / Account / Demo 0 / Network / Ethereum / Token / USDC / Amount / 100 USDC Change / Spender / 0x8787 / 0Bca / 3F3f / D633 / 5C3F / 4ce8 / 392D / 6935 / 0B4f / A4E2 / Check the spender and the amount on Lensly before you approve. / Show to Lensly / Refuse

| Element | 100% | 200% |
|---|---|---|
| amountRow | [20, 493, 320, 45] | [20, 705.4, 320, 99.2] |
| domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| sheet | [0, 170, 360, 610] | [0, 40, 360, 600] |
| warn | [20, 275, 320, 40] | [20, 272.1, 320, 107.9] |
| warn2 | [20, 315, 320, 42] | [20, 380, 320, 144.5] |

##### Permit Less Than Asked (permitless)
When: The same for a signed permit. A site can also refuse the changed signature.
Text: app.aave.com / Ethereum · Demo 0 / Website content / app.aave.com draws this area. Lumio does not. / Let a Contract Spend Your USDC? / Requested by app.aave.com / This spender can move up to 100 USDC, now and later. / app.aave.com asked for Unlimited. With a lower amount, the site can refuse the signature, or the next step can fail. / Account / Demo 0 / Network / Ethereum / Token / USDC / Amount / 100 USDC Change / Use By / 14 Dec 2026, 15:02 / Spender / 0x8787 / 0Bca / 3F3f / D633 / 5C3F / 4ce8 / 392D / 6935 / 0B4f / A4E2 / Signing sends no transaction. The signature can be used until the Use By time, and what it allows can last longer. / Check the spender and the amount on Lensly before you approve. / Show to Lensly / Refuse

| Element | 100% | 200% |
|---|---|---|
| amountRow | [20, 405, 320, 45] | [20, 740, 320, 99.2] |
| domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| sheet | [0, 64, 360, 716] | [0, 40, 360, 600] |
| warn | [20, 169, 320, 40] | [20, 272.1, 320, 107.9] |
| warn2 | [20, 209, 320, 60] | [20, 380, 320, 179.1] |

#### Several Transactions

##### Several Requests: Solana (solmany)
When: A Solana request with several transactions. Lumio signs them one by one and gives the site nothing until all are signed. Each block says what it does, or Program Lumio does not read.
Text: jup.ag / Solana · Demo 0 / Website content / jup.ag draws this area. Lumio does not. / Sign 2 Requests from jup.ag? / Neither Lumio nor Lensly can confirm the amounts of a program they do not read. These requests can move funds from this account. / Solana accepts a transaction for about a minute. With two to sign, the request can expire before both are back. / Account / Demo 0 / Network / Solana / TRANSACTION 1 OF 2 / Program Lumio does not read / Network fee 0.000005 SOL / JUP6 / LkbZ / bjS1 / jKKw / apdH / Ny74 / zcZ3 / tLUZ / oi5Q / NyVT / aV4 / TRANSACTION 2 OF 2 / Send 0.002 SOL / Network fee 0.000005 SOL / To / 7xKX / tg2C / W87d / 97TX / JSDp / bD5j / Bkhe / TqA8 / 3TZR / uJos / gAsU / Lensly signs one at a time, so there are two scans for each. jup.ag gets the signatures only when both are signed. / Show 1 of 2 to Lensly / Refuse All

| Element | 100% | 200% |
|---|---|---|
| domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| item1 | [20, 361, 320, 122] | [20, 681, 320, 277.7] |
| item2 | [20, 483, 320, 135] | [20, 958.7, 320, 271] |
| primary | [18, 674, 324, 46] | [18, 493, 324, 87] |
| sheet | [0, 69, 360, 711] | [0, 40, 360, 600] |
| warn | [20, 157, 320, 58] | [20, 205.5, 320, 177.1] |
| warn2 | [20, 215, 320, 60] | [20, 382.6, 320, 179.1] |

##### Show 1 of 2 to Lensly (qr-many)
When: The approved Show to Lensly page with the count above the title.
Text: Lensly Signs / Lumio / · · ◆ · · / Lensly / TRANSACTION 1 OF 2 / Show This to Lensly / This code moves. Hold steady until Lensly shows the details. / Brightness raised while the code shows / Solana: scan back within about a minute. / Next: Scan Lensly's Reply / Cancel Request

| Element | 100% | 200% |
|---|---|---|
| primary | [18, 674, 324, 46] | [18, 493, 324, 87] |
| step | [20, 138, 320, 20] | [20, 181.3, 320, 34] |
| warn | [20, 456.5, 320, 34] | [20, 112, 320, 69.3] |

##### Several Requests Expired (solmany-expired)
When: A Solana reply in a batch came back too late. No signature goes to the site.
Text: This Request Expired / Solana accepts a transaction for about a minute. The two were not both signed in time, so Lumio gave jup.ag no signature. / Start again on jup.ag. Keep Lensly unlocked and close by. / Back to jup.ag

| Element | 100% | 200% |
|---|---|---|
| primary | [18, 722, 324, 46] | [18, 576.5, 324, 51.5] |

#### Network

##### Switch Network (switch)
When: A switch or add request for a network Lumio already has, built in or custom. The Networks settings are not changed.
Text: app.uniswap.org / Ethereum · Demo 0 / Website content / app.uniswap.org draws this area. Lumio does not. / Switch to Base? / Requested by app.uniswap.org / From / Ethereum / To / Base / Account / Demo 0 / 0xf39F / d6e5 / 1aad / 88F6 / F4ce / 6aB8 / 8272 / 79cf / fFb9 / 2266 / Your address is the same on both networks. Switching moves no funds. / Switch to Base / Stay on Ethereum

| Element | 100% | 200% |
|---|---|---|
| domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| sheet | [0, 344, 360, 436] | [0, 40, 360, 600] |

##### On the New Network (switched)
When: After Switch: the bar names the new network.
Text: app.uniswap.org / Base · Demo 0 / Website content / app.uniswap.org draws this area. Lumio does not.

| Element | 100% | 200% |
|---|---|---|
| domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |

##### Network Not in Lumio (r-net)
When: A switch or add request for a network Lumio does not have.
Text: app.uniswap.org / Ethereum · Demo 0 / Website content / app.uniswap.org draws this area. Lumio does not. / Network Not in Lumio / From app.uniswap.org / app.uniswap.org asked to use a network with chain ID 31337, which Lumio does not have. Lumio does not add a network that a site describes. / If you trust it, add it yourself in Settings, Networks. / Back to app.uniswap.org

| Element | 100% | 200% |
|---|---|---|
| domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| primary | [18, 722, 324, 46] | [18, 541, 324, 87] |
| reason | [20, 610, 320, 74] | [20, 206.2, 320, 245.6] |
| sheet | [0, 530, 360, 250] | [0, 49.9, 360, 590.1] |

#### Cannot Be Signed

##### Refused: Solana Message (r-solmsg)
When: Any Solana message request whose bytes are not a valid off-chain message for the connected account. True of every released Lensly.
Text: jup.ag / Solana · Demo 0 / Website content / jup.ag draws this area. Lumio does not. / Request Refused / From jup.ag / jup.ag asked you to sign a plain message. Lensly reads Solana messages only in the off-chain message format, so Lumio did not pass it to Lensly. / A sign-in that needs this message cannot finish. / Back to jup.ag

| Element | 100% | 200% |
|---|---|---|
| domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| primary | [18, 722, 324, 46] | [18, 576.5, 324, 51.5] |
| reason | [20, 610, 320, 74] | [20, 241.7, 320, 245.6] |
| sheet | [0, 530, 360, 250] | [0, 85.4, 360, 554.6] |

##### Refused: Lookup Table (r-lookup)
When: A transfer, approval, authority change, account close or nonce withdrawal that names an account from a lookup table: the check Lensly runs (SolanaRequestCheck.requestOnlyRefusal). Other lookup-table transactions are passed on, and Lensly shows them with a lookup warning.
Text: jup.ag / Solana · Demo 0 / Website content / jup.ag draws this area. Lumio does not. / Request Refused / From jup.ag / This transaction moves funds or control using an account from an address lookup table. Lensly cannot check that account offline and refuses it, so Lumio did not pass it to Lensly. / Nothing was signed. / Back to jup.ag

| Element | 100% | 200% |
|---|---|---|
| domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| primary | [18, 722, 324, 46] | [18, 576.5, 324, 51.5] |
| reason | [20, 588, 320, 96] | [20, 236.7, 320, 285.2] |
| sheet | [0, 508, 360, 272] | [0, 80.4, 360, 559.6] |

##### Refused: Another Network's Data (r-chain)
When: Typed data whose domain names another chain than the connected one.
Text: app.uniswap.org / Ethereum · Demo 0 / Website content / app.uniswap.org draws this area. Lumio does not. / Request Refused / From app.uniswap.org / app.uniswap.org asked you to sign data for a network with chain ID 10. This connection is on Ethereum, so Lumio did not pass it to Lensly. / Nothing was signed. / Back to app.uniswap.org

| Element | 100% | 200% |
|---|---|---|
| domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| primary | [18, 722, 324, 46] | [18, 541, 324, 87] |
| reason | [20, 610, 320, 74] | [20, 240.8, 320, 245.6] |
| sheet | [0, 530, 360, 250] | [0, 84.5, 360, 555.5] |

##### Refused: Unreadable (r-unreadable)
When: A request or typed data that does not parse.
Text: app.aave.com / Ethereum · Demo 0 / Website content / app.aave.com draws this area. Lumio does not. / Request Refused / From app.aave.com / Lumio could not read what app.aave.com asked you to sign, so it did not pass it to Lensly. / Nothing was signed. / Back to app.aave.com

| Element | 100% | 200% |
|---|---|---|
| domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| primary | [18, 722, 324, 46] | [18, 541, 324, 87] |
| reason | [20, 632, 320, 52] | [20, 320, 320, 166.4] |
| sheet | [0, 552, 360, 228] | [0, 163.7, 360, 476.3] |

##### Refused: New Contract (r-create)
When: A transaction with no target address.
Text: app.uniswap.org / Ethereum · Demo 0 / Website content / app.uniswap.org draws this area. Lumio does not. / Request Refused / From app.uniswap.org / app.uniswap.org asked to create a new contract. Lensly does not sign that, so Lumio did not pass it to Lensly. / Nothing was signed. / Back to app.uniswap.org

| Element | 100% | 200% |
|---|---|---|
| domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| primary | [18, 722, 324, 46] | [18, 541, 324, 87] |
| reason | [20, 610, 320, 74] | [20, 280.4, 320, 206] |
| sheet | [0, 530, 360, 250] | [0, 124.1, 360, 515.9] |

#### Send Results

##### Sent to the Network (sent)
When: The site asked Lumio to send and the network accepted the transaction. The title names the network.
Text: app.aave.com / Ethereum · Demo 0 / Sent to Ethereum / The network accepted it. It can still fail to confirm. / Website content / app.aave.com draws this area. Lumio does not.

| Element | 100% | 200% |
|---|---|---|
| domain | [53, 45.5, 254, 20] | [53, 44, 254, 36] |
| domainBar | [51, 41.5, 258, 45] | [51, 40, 258, 77.3] |
| strip | [0, 89, 360, 57] | [0, 118.3, 360, 122.6] |

##### The Network Did Not Take It (notsent)
When: The network's answer shows that it did not take the transaction. Try Again only when the same signed bytes can be sent again, as Lumio's send does today.
Text: Nothing Left Your Account / Ethereum did not take the transaction, and app.aave.com was told that it failed. / What the network said / insufficient funds for gas * price + value / Try Again / Back to app.aave.com

| Element | 100% | 200% |
|---|---|---|
| primary | [18, 674, 324, 46] | [18, 497.5, 324, 51.5] |

##### Send Not Confirmed (unknown)
When: No clear answer from the network.
Text: We Couldn't Confirm It Was Sent / The transaction may have reached Ethereum. Check the account's activity before you try again. / Try Again sends the same signed transaction. Lensly does not need to sign it again. / Try Again / Back to app.aave.com

| Element | 100% | 200% |
|---|---|---|
| primary | [18, 674, 324, 46] | [18, 497.5, 324, 51.5] |

#### Connected Sites

##### Settings With Connected Sites (settings-sites)
When: One new row in Settings, after Token Approvals.
Text: Settings / Finish Setting Up / 2 of 3 / Set a Duress Password / Display / Balances shown · USD · Follow system theme / Transactions / Spam hidden · 60 s last chance before sending / Wallets / 1 wallet paired / Networks / 3 chains on · Bitcoin default / Data Providers / 9 of 11 sources on / Address Book / 1 wallet · 2 saved addresses / Token Approvals / What apps can spend from your addresses / Connected Sites / 3 sites can ask you to sign / Security / Entry gesture: Two-finger double tap / About Lumio / Version 0.1.0 · Licences / Home / Accounts / Portfolio / Explore / Settings

| Element | 100% | 200% |
|---|---|---|
| sitesRow | [20, 621, 320, 62] | [20, 1034.3, 320, 122.6] |

##### Connected Sites (sites)
When: Every site with a permission in the current wallet.
Text: Connected Sites / app.aave.com / Aave · Ethereum · Demo 0 / jup.ag / Jupiter · Solana · Demo 0 / B / beefy.finance / Not in Lumio's list · Ethereum · Demo 0 / A connected site can see an address and can ask you to sign. Connecting alone cannot move funds.

| Element | 100% | 200% |
|---|---|---|
| site-aave | [20, 88, 320, 62] | [20, 110, 320, 122.6] |
| site-jup | [20, 150, 320, 62] | [20, 232.6, 320, 122.6] |
| site-unlisted | [20, 212, 320, 62] | [20, 355.3, 320, 122.6] |

##### Disconnect a Site (sites-remove)
When: Tap on a site's row.
Text: Connected Sites / app.aave.com / Aave · Ethereum · Demo 0 / jup.ag / Jupiter · Solana · Demo 0 / B / beefy.finance / Not in Lumio's list · Ethereum · Demo 0 / A connected site can see an address and can ask you to sign. Connecting alone cannot move funds. / Disconnect app.aave.com? / app.aave.com has to ask again before Lumio gives it this address. / It has seen the address and can still look it up. Disconnecting does not revoke token approvals or trading keys that you signed. / Disconnect / Keep Connected

| Element | 100% | 200% |
|---|---|---|
| primary | [18, 674, 324, 46] | [18, 528.5, 324, 51.5] |
| sheet | [0, 460, 360, 320] | [0, 43.1, 360, 596.9] |
| site-aave | [20, 88, 320, 62] | [20, 110, 320, 122.6] |
| site-jup | [20, 150, 320, 62] | [20, 232.6, 320, 122.6] |
| site-unlisted | [20, 212, 320, 62] | [20, 355.3, 320, 122.6] |

##### No Connected Sites (sites-empty)
When: Nothing connected, or the last site disconnected.
Text: Connected Sites / No Connected Sites / A site shows here after you connect to it.

#### Failed Read With an Earlier Value

##### Explore: Failed Read, Earlier Value (explore-pos-stale)
When: A read failed and an earlier figure exists: it stays, with its time (as of), as Portfolio does with old prices.
Text: Explore / Search or type a web address / All / Ethereum / Solana / Trade Perps / ◆ Hyperliquid: as of 13:42 / +$177.50 / 2 open / Swap / Uniswap, PancakeSwap, 1inch and 12 more / Lend and Borrow / ◆ Aave: as of 13:42 / $17,199.10 / $4,500.00 owed / Stake / ◆ Lido: as of 13:42 / $17,142.80 / 4.0000 stETH / More / Yield, Restaking, Bridge, NFTs, Names, Multisig and Voting, Real-World Assets / Some positions could not be read again. They show earlier figures. Lumio cannot read positions on 22 listed apps. Each is marked in its category list. / Each app is another company's website. A listing is not a safety check. / Network / Chains, L2s and data providers / RECENT / Clear / Jupiter / jup.ag / S / beefy.finance / Not in Lumio's list / LEARN AIRVAULT / How the Air Gap Works / 2 min read / Reading a Review on Lensly / 1 min read / Home / Accounts / Portfolio / Explore / Settings

| Element | 100% | 200% |
|---|---|---|
| cats | [20, 184, 320, 381] | [20, 239.8, 320, 1031] |
| chips | [20, 140, 320, 44] | [20, 187.2, 320, 52.6] |
| field | [20, 92, 320, 48] | [20, 92, 320, 95.2] |
| networkRow | [20, 620, 320, 62] | [20, 1391.7, 320, 122.6] |
| posNote | [20, 506, 320, 59] | [20, 1062.9, 320, 207.9] |
| recent | [20, 683, 320, 162] | [20, 1515.3, 320, 232.6] |

##### Lend and Borrow: Failed Read, Earlier Value (lend-pos-stale)
When: The row keeps its figures and gets the time and Retry.
Text: Lend and Borrow / All / Ethereum / Solana / Aave / Supplied 3 WETH / $12,857.10 / Borrowed 4,000 USDC / $4,000.00 / Health factor / 2.67 / ◆ Not read again. As of 13:42. / Retry / Compound / Supplied 2,500 USDC / $2,500.00 / Kamino / Supplied 10 SOL / $1,842.00 / Borrowed 500 USDC / $500.00 / Loan to value / 27% / Morpho / app.morpho.org · Positions not read / Spark / app.spark.finance · No position found / Sky / app.sky.money · Formerly Maker · No position found / Jupiter Lend / jup.ag · Same site as Jupiter · Positions not read / Lista DAO / lista.org · Lista Lending · Positions not read / Fluid / fluid.io · Positions not read / Euler / app.euler.finance · Positions not read / Venus / venus.io · Positions not read / BENQI / app.benqi.fi · Avalanche · Positions not read / Save / save.finance · Formerly Solend · Positions not read / Each app is another company's website. A listing is not a safety check.

| Element | 100% | 200% |
|---|---|---|
| chips | [20, 88, 320, 44] | [20, 110, 320, 52.6] |
| positions | [20, 132, 320, 973] | [20, 162.6, 320, 2074.7] |

##### Your Aave Position: Failed Read, Earlier Value (pos-aave-stale)
When: Position Details with the earlier figures.
Text: Aave / Aave / app.aave.com / Account / Demo 0 / Network / Ethereum / Aave could not be read again. These figures are as of 13:42. / Retry / Supplied / 3 WETH / $12,857.10 / Borrowed / 4,000 USDC / $4,000.00 / Health factor / 2.67 / Read from Ethereum · As of 13:42 / Changes happen on app.aave.com. Signing happens on Lensly. / Open Aave

| Element | 100% | 200% |
|---|---|---|
| primary | [18, 722, 324, 46] | [18, 576.5, 324, 51.5] |
| warn | [20, 230, 320, 52] | [20, 297.1, 320, 119.9] |

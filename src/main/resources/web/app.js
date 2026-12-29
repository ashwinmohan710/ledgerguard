const $ = (id) => document.getElementById(id);
const NS = "http://www.w3.org/2000/svg";
const KINDS = { cycle: "Ring", "fan-out": "One paying many", "fan-in": "Many paying one" };
let cases = [];
let picked = null;
let drawn = "";

const money = (t) => `${Number(t.amount).toLocaleString("en-US", { maximumFractionDigits: 0 })} ${t.currency}`;
const when = (minute) => new Date(minute * 60000).toLocaleString("en-GB", { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit", timeZone: "UTC" });
const short = (account) => account.split("-")[1];

function element(tag, text, className) {
  const node = document.createElement(tag);
  if (text !== undefined) node.textContent = text;
  if (className) node.className = className;
  return node;
}

/** Where each account is pinned: a ring for loops, a hub with spokes for fans. */
const SHOWN = 14;

function layout(item, width, height) {
  const hub = item.kind === "fan-out" ? item.transfers[0].from : item.kind === "fan-in" ? item.transfers[0].to : null;
  const accounts = [...new Set(item.transfers.flatMap((t) => [t.from, t.to]))];
  const rim = item.kind === "cycle" ? item.transfers.map((t) => t.from) : accounts.filter((a) => a !== hub);
  if (item.kind === "cycle") {
    // Walk the loop so neighbours on the board are neighbours in the money trail.
    const next = new Map(item.transfers.map((t) => [t.from, t.to]));
    rim.length = 0;
    for (let a = item.transfers[0].from; a && !rim.includes(a); a = next.get(a)) rim.push(a);
  }
  const spots = new Map();
  rim.forEach((account, i) => {
    const angle = (i / rim.length) * Math.PI * 2 - Math.PI / 2;
    spots.set(account, [width / 2 + Math.cos(angle) * (width / 2 - 70), height / 2 + Math.sin(angle) * (height / 2 - 48)]);
  });
  if (hub) spots.set(hub, [width / 2, height / 2]);
  return { spots, hub };
}

function draw() {
  const board = $("pins");
  const full = cases.find((c) => c.key === picked);
  // A very large fan is unreadable all at once, so pin its largest transfers and say how many are left.
  const large = full && full.kind !== "cycle" && full.transfers.length > SHOWN;
  const kept = large && new Set([...full.transfers].sort((a, b) => b.amount - a.amount).slice(0, SHOWN));
  const item = large ? { ...full, transfers: full.transfers.filter((t) => kept.has(t)) } : full;
  const signature = full ? `${full.key}/${full.transfers.length}/${board.clientWidth}` : "none";
  if (signature === drawn) return;
  drawn = signature;
  board.replaceChildren();
  $("note").replaceChildren();
  if (!item) {
    board.append(element("p", "No cases yet. Send the transfers and they will be pinned here.", "empty"));
    return;
  }
  const width = board.clientWidth;
  const height = board.clientHeight;
  const { spots, hub } = layout(item, width, height);
  const strings = document.createElementNS(NS, "svg");
  strings.setAttribute("viewBox", `0 0 ${width} ${height}`);
  board.append(strings);
  item.transfers.forEach((t) => {
    const [x1, y1] = spots.get(t.from);
    const [x2, y2] = spots.get(t.to);
    const path = document.createElementNS(NS, "path");
    path.setAttribute("d", `M${x1} ${y1}Q${(x1 + x2) / 2} ${(y1 + y2) / 2 + 22} ${x2} ${y2}`);
    const title = document.createElementNS(NS, "title");
    title.textContent = `${short(t.from)} paid ${short(t.to)} ${money(t)}`;
    path.append(title);
    strings.append(path);
    const tag = element("span", money(t), "amount");
    // Sit the tag nearer the receiving end, so spokes do not pile up in the middle.
    const along = item.kind === "fan-out" ? 0.62 : item.kind === "fan-in" ? 0.38 : 0.5;
    tag.style.left = `${x1 + (x2 - x1) * along}px`;
    tag.style.top = `${y1 + (y2 - y1) * along + 10}px`;
    board.append(tag);
  });
  for (const [account, [x, y]] of spots) {
    const card = element("div", undefined, account === hub ? "card hub" : "card");
    card.style.left = `${x}px`;
    card.style.top = `${y}px`;
    card.append(element("b", short(account)), element("small", `bank ${account.split("-")[0]}`));
    board.append(card);
  }
  const first = full.transfers[0].minute;
  const last = full.transfers[full.transfers.length - 1].minute;
  const size = large ? `${full.transfers.length} transfers, the ${SHOWN} largest pinned` : `${full.transfers.length} transfers`;
  $("note").append(
    element("b", KINDS[item.kind]),
    element("span", `${size}, ${when(first)} to ${when(last)}`),
    element("span", item.laundering ? "Dataset label: laundering" : "Dataset label: ordinary. A false alarm.", item.laundering ? "stamp yes" : "stamp no"),
  );
}

function list() {
  $("queue").replaceChildren(
    ...cases.slice(0, 80).map((c) => {
      const row = element("li");
      const button = element("button");
      button.setAttribute("aria-pressed", String(c.key === picked));
      button.append(element("b", KINDS[c.kind]), element("span", `${c.transfers.length} transfers from ${short(c.transfers[0].from)}`));
      button.onclick = () => {
        picked = c.key;
        list();
        draw();
      };
      row.append(button);
      return row;
    }),
  );
}

async function refresh() {
  const state = await (await fetch("/api/state")).json();
  $("applied").textContent = `${state.applied.toLocaleString()} of ${state.total.toLocaleString()}`;
  $("repeats").textContent = state.repeats.toLocaleString();
  $("workers").textContent = state.killed ? `${state.workers} (${state.killed} killed)` : state.workers;
  $("run").disabled = state.busy;
  $("chaos").disabled = state.busy || state.applied === 0;
  $("step").textContent = state.busy ? `Working: ${state.step}` : state.killed && state.repeats ? "Done. Check the balances." : "";
  const audit = state.audit;
  const complete = !state.busy && state.applied === state.total;
  $("match").textContent = complete ? (audit.match ? `all ${audit.accounts.toLocaleString()} match` : `${audit.wrong} wrong`) : "checked when done";
  $("audit").className = complete ? (audit.match ? "good" : "bad") : "";
  const s = state.score;
  $("score").textContent = s.cases ? `${s.cases} flagged, ${s.right} are labelled laundering. They cover ${s.caught} of ${s.attempts} schemes.` : "";
  const next = await (await fetch("/api/cases")).json();
  if (next.length !== cases.length || !state.busy) {
    cases = next;
    if (!cases.some((c) => c.key === picked)) picked = (cases.find((c) => c.kind === "cycle" && c.laundering) ?? cases[0])?.key ?? null;
    list();
  }
  draw();
}

async function loop() {
  try {
    await refresh();
  } catch {
    $("step").textContent = "Lost contact with the server.";
  }
  setTimeout(loop, 1200);
}

$("run").onclick = () => fetch("/api/run", { method: "POST" });
$("chaos").onclick = () => fetch("/api/chaos", { method: "POST" });
window.addEventListener("resize", draw);
loop();

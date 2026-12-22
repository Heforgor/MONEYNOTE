"use strict";
const $ = id => document.getElementById(id);
const root = document.documentElement;
const views = Object.entries({daily:"일일",calendar:"달력",year:"월별",batch:"연속 입력",favorites:"자주사용",search:"검색·필터",stats:"통계",assets:"자산",budgets:"예산",memos:"메모",settings:"화면 설정"});
const kinds = {INCOME:"수입",EXPENSE:"지출",TRANSFER:"이체"};
const colors = {DEFAULT:"기본",ROSE:"로즈",SAND:"샌드",MINT:"민트",BLUE:"파랑"};
let page = "daily", data, offset = 0, day = "", serial = 0, detailSerial = 0, saving = false;
const defaultFilter = {query:"",kind:"",asset:"",category:"",all:true,start:"",end:"",low:"",high:"",tag:""};
let filter = {...defaultFilter};
let stats = {statsPeriod:"MONTH",statsStart:"",statsEnd:"",statsKind:"EXPENSE",statsGroup:""};
let batchRows = [], batchDirty = false;
const batchDefaults = {holdDay:true,holdAsset:true,repeat:false};
const month = $("month");
const today = new Date();
month.value = today.getFullYear() + "-" + String(today.getMonth()+1).padStart(2,"0");

function node(tag, text, cls) {
    const result = document.createElement(tag);
    if (text !== undefined && text !== null) result.textContent = text;
    if (cls) result.className = cls;
    return result;
}
// MONEYNOTE mobile LineIcon paths use a 24 × 24 viewport and a rounded 1.6 stroke.
const glyphs = {
    Book: "M6 3H17Q20 3 20 6V18Q20 21 17 21H6Q3 21 3 18V6Q3 3 6 3Z M7 4V20 M10 9H16 M10 13H16",
    Calendar: "M5 5H19Q21 5 21 7V19Q21 21 19 21H5Q3 21 3 19V7Q3 5 5 5Z M7 3V7 M17 3V7 M3 10H21 M8 14H10 M14 14H16 M8 17H10",
    Chart: "M3 20H21 M6 17V12 M12 17V5 M18 17V9",
    Coins: "M15 11C15 12.5 12.3 14 9 14S3 12.5 3 11 5.7 8 9 8 15 9.5 15 11Z M3 11V18C3 19.5 5.7 21 9 21S15 19.5 15 18V11 M3 14.5C3 16 5.7 17.5 9 17.5S15 16 15 14.5 M10 8V6C10 4.5 12.7 3 16 3S22 4.5 22 6V14C22 15.5 19.3 17 16 17 M10 6C10 7.5 12.7 9 16 9S22 7.5 22 6 M15 13C18.8 13 22 11.5 22 10",
    Budget: "M4 5H20V19H4Z M4 9H20 M7 13H10 M7 16H12 M15 13H17 M15 16H17",
    MemoList: "M5 3H19V21H5Z M8 6H10V8H8Z M12 7H16 M8 10.5H10V12.5H8Z M12 11.5H16 M8 15H10V17H8Z M12 16H16",
    Settings: "M10 3H14L15 6L18 6L20 9L18 12L20 15L18 18H15L14 21H10L9 18H6L4 15L6 12L4 9L6 6H9Z M15 12A3 3 0 1 1 9 12A3 3 0 1 1 15 12",
    Star: "M12 3L15 9L22 10L17 15L18 22L12 19L6 22L7 15L2 10L9 9Z",
    Search: "M17 10A7 7 0 1 1 3 10A7 7 0 1 1 17 10 M15 15L21 21",
    Spreadsheet: "M5 3H15L19 7V21H5Z M15 3V7H19 M8 10H16 M8 14H16 M8 18H16 M12 10V18",
    Add: "M5 12H19 M12 5V19",
    Left: "M15 5L8 12L15 19",
    Right: "M9 5L16 12L9 19",
    Close: "M6 6L18 18 M18 6L6 18",
    Restore: "M4 4V10H10 M4 10A8 8 0 1 1 6 19",
    Delete: "M4 6H20 M9 6V4H15V6 M6 6L7 20H17L18 6 M10 10V16 M14 10V16",
    Copy: "M8 8H20V20H8Z M16 8V4H4V16H8",
    Edit: "M4 16L16 4Q17 3 18 4L20 6Q21 7 20 8L8 20L3 21Z M14 6L18 10",
};
const pageIcons = {
    daily:"Book", calendar:"Calendar", year:"Chart", batch:"Spreadsheet", favorites:"Star",
    search:"Search", stats:"Chart", assets:"Coins", budgets:"Budget", memos:"MemoList", settings:"Settings"
};
const actionIcons = {"삭제":"Delete","복사":"Copy","자주사용 등록":"Star","등록 해제":"Star","수정":"Edit","새로고침":"Restore"};

function icon(name) {
    const graphic = svgNode("svg", {viewBox:"0 0 24 24", class:"line-icon", "aria-hidden":"true"});
    graphic.append(svgNode("path", {d:glyphs[name]}));
    return graphic;
}
function buttonLabel(control, title, glyph) {
    control.replaceChildren(...(glyph ? [icon(glyph)] : []), ...(title ? [document.createTextNode(title)] : []));
}
function emptyState(message) {
    const state = node("p",null,"no-funds");
    state.append(icon("Book"),document.createTextNode(message));
    return state;
}
function button(title, action, cls, glyph=(cls==="link" ? undefined : actionIcons[title])) {
    const b = node("button", title, cls);
    b.type = "button";
    if (glyph) buttonLabel(b, title, glyph);
    b.addEventListener("click", action);
    return b;
}
function confirmAction(message) {
    const dialog = $("confirm-dialog");
    if (dialog.open) return Promise.resolve(false);
    $("confirm-message").textContent = message;
    dialog.returnValue = "";
    dialog.showModal();
    return new Promise(resolve=>{
        dialog.addEventListener("close", ()=>resolve(dialog.returnValue==="confirm"), {once:true});
    });
}
function uuid() {
    const a = crypto.getRandomValues(new Uint8Array(16));
    a[6] = (a[6]&15)|64;
    a[8] = (a[8]&63)|128;
    const s = Array.from(a, n=>n.toString(16).padStart(2,"0")).join("");
    return [s.slice(0,8),s.slice(8,12),s.slice(12,16),s.slice(16,20),s.slice(20)].join("-");
}
function money(value) { return new Intl.NumberFormat("ko-KR").format(BigInt(value || "0")) + "원"; }
function label(items, id) { return items.find(item=>item.id===id)?.name ?? "—"; }
function tone(kind) { return kind==="INCOME" ? "income" : kind==="EXPENSE" ? "expense" : ""; }
function notice(text="") { $("notice").textContent=text; }

async function request(path, payload) {
    const opts = {headers:{"X-MoneyNote":"1"}, cache:"no-store", signal:AbortSignal.timeout(12000)};
    if (payload) {
        opts.method="POST";
        opts.headers["Content-Type"]="application/json";
        opts.body=JSON.stringify(payload);
    }
    const response=await fetch("/api/"+path,opts);
    const json=await response.json();
    if (!response.ok) {
        if (response.status===401 && path!=="pair") disconnect("연결이 종료되었습니다. 휴대폰에서 다시 연결하세요.");
        throw Error(json.error || "요청에 실패했습니다.");
    }
    return json;
}
function disconnect(message="") {
    serial++;
    data=undefined;
    $("workspace").hidden=true;
    $("view").replaceChildren();
    $("nav").replaceChildren();
    closeEditor();
    notice();
    $("pairing").hidden=false;
    $("pair-error").textContent=message;
    $("pin").value="";
}
function connected() {
    $("pairing").hidden=true;
    $("workspace").hidden=false;
    return refresh();
}
$("pair-form").addEventListener("submit", async event=>{
    event.preventDefault();
    const submit=event.submitter;
    submit.disabled=true;
    $("pair-error").textContent="";
    try {
        await request("pair",{pin:$("pin").value.trim()});
        $("pin").value="";
        await connected();
    } catch(e) { $("pair-error").textContent=e.message; }
    finally { submit.disabled=false; }
});
setInterval(async ()=>{
    if ($("workspace").hidden) return;
    try { await request("session"); }
    catch (_) { if (!$("workspace").hidden) disconnect("휴대폰과의 연결이 끊어졌습니다."); }
},15000);

window.addEventListener("focus",()=>{
    if (!$("workspace").hidden && !saving && ["daily","calendar","year","assets","budgets","memos","favorites"].includes(page) &&
        $("close-detail").hidden) refresh();
});

function closeEditor() {
    detailSerial++;
    $("detail-title").textContent="거래 상세";
    $("detail").replaceChildren(node("p","거래를 선택하거나 새 거래를 추가하세요.","muted"));
    $("close-detail").hidden=true;
    document.querySelectorAll(".trade-table button[aria-pressed=true]").forEach(b=>b.setAttribute("aria-pressed","false"));
}
async function changePage(view) {
    if (saving || view===page) return;
    if (page==="batch" && batchDirty) {
        if (!await confirmAction("저장하지 않은 거래가 있습니다. 연속 입력에서 나갈까요?")) return;
        clearBatch();
    }
    page=view;
    data=undefined;
    offset=0;
    day="";
    closeEditor();
    refresh();
}
function move(delta) {
    const [year,m]=month.value.split("-").map(Number);
    const target=new Date(Date.UTC(year,m-1+delta*(page==="year" || page==="stats" && stats.statsPeriod==="YEAR"?12:1),1));
    if (!Number.isFinite(target.valueOf())) return;
    month.value=target.toISOString().slice(0,7);
    day="";
    offset=0;
    refresh();
}
buttonLabel($("previous"), "", "Left");
buttonLabel($("next"), "", "Right");
buttonLabel($("close-detail"), "", "Close");
buttonLabel($("refresh"), "새로고침", "Restore");
document.querySelectorAll(".brand-mark").forEach(mark=>mark.append(icon("Book")));
$("previous").onclick=()=>move(-1);
$("next").onclick=()=>move(1);
month.onchange=()=>{offset=0;day="";refresh();};
$("refresh").onclick=()=>refresh();
$("close-detail").onclick=closeEditor;
$("add").onclick=()=>{
    if (!data) return;
    if (page==="assets") assetEditor(null);
    else if (page==="budgets") budgetEditor(null);
    else if (page==="memos") memoEditor(null);
    else tradeEditor({id:uuid(),day:day || data.today,time:new Date().toTimeString().slice(0,5),kind:"EXPENSE",tagIds:[]});
};
document.addEventListener("keydown", event=>{
    if (event.key==="Escape" && !$("confirm-dialog").open && !saving && !$("close-detail").hidden) closeEditor();
});
async function refresh() {
    const version=++serial;
    notice();
    $("workspace").dataset.page=page;
    $("title").textContent=views.find(([key])=>key===page)[1];
    $("nav").replaceChildren(...views.map(([key,title])=>{
        const b=button(title,()=>changePage(key),null,pageIcons[key]);
        if (key===page) b.setAttribute("aria-current","page");
        return b;
    }));
    $("period").hidden=["settings","favorites","assets","batch"].includes(page) || page==="stats" && stats.statsPeriod==="CUSTOM";
    $("add").hidden=["settings","favorites","stats","batch"].includes(page);
    const addTitle = {assets:"자산 추가", budgets:"예산 추가", memos:"메모 추가"};
    buttonLabel($("add"), addTitle[page] || "거래 추가", "Add");
    if (page==="settings") { settings(); return; }
    try {
        const value=await request("state", {view:page,month:month.value,offset,day,...filter,...stats});
        if (version!==serial) return;
        data=value;
        if (typeof data.offset==="number") offset=data.offset;
        render();
    } catch(e) { if (version===serial) notice(e.message); }
}
function summary(value, labels=["수입","지출","합계"], keys=["income","expense","net"]) {
    const box=node("div",null,"summary");
    labels.forEach((title,i)=>{
        const cell=node("div",title,"muted");
        cell.append(node("strong",money(value[keys[i]]),i===0?"income":i===1?"expense":""));
        box.append(cell);
    });
    return box;
}
function table(headers, rows, className="") {
    if (!rows.length) return emptyState("표시할 내역이 없습니다.");
    const el=node("table",null,"table"+(className ? " "+className : "")), head=el.createTHead().insertRow();
    headers.forEach(title=>head.append(node("th",title)));
    const body=el.createTBody();
    for(const cells of rows) {
        const row=body.insertRow();
        for(const cell of cells) {
            const td=row.insertCell();
            if(cell instanceof HTMLElement) td.append(cell);
            else td.textContent=cell ?? "";
        }
    }
    return el;
}
function render() {
    const area=$("view");
    area.replaceChildren();
    if (["daily","calendar","year","search","stats"].includes(page)) area.append(summary(data.summary));
    if (page==="search") area.append(searchForm());
    if (page==="daily" || page==="search") {
        if (day && page==="daily") area.append(button(day+" · 월 전체 보기",()=>{day="";offset=0;refresh();}));
        area.append(tradeList(),pager());
    }
    if(page==="calendar") area.append(calendar());
    if(page==="year") area.append(table(["월","수입","지출","합계"],data.points.map(row=>[
        button(row.key,()=>{month.value=row.key;changePage("daily");},"link"),
        node("span",money(row.income),"income"),node("span",money(row.expense),"expense"),money(row.net)
    ]),"month-table"));
    if(page==="stats") area.append(statisticsView());
    if(page==="batch") area.append(batchEditor());
    if(page==="assets") {
        area.append(summary(data.assetTotals,["자산","부채","순자산"],["assets","debt","net"]), assetGroups());
    }
    if(page==="budgets") area.append(table(["분류","설정 금액","사용","잔액","사용률"],data.budgets.map(item=>[
        button(item.categoryId?label(data.categories,item.categoryId):"전체 예산",()=>budgetEditor(item),"link"),
        money(item.amount),money(item.used),node("span",money(item.remaining),BigInt(item.remaining)<0n?"expense":""),
        budgetMeter(item)
    ]),"budget-table"));
    if(page==="memos") area.append(table(["날짜","메모","색상"],data.memos.map(item=>[
        item.day,button((item.pinned?"고정 · ":"")+(item.title||item.body.slice(0,75)),()=>memoEditor(item),"link"),
        node("span",colors[item.color],"memo-swatch "+item.color.toLowerCase())
    ])));
    if(page==="favorites") area.append(table(["종류","내용","분류","자산","금액"],data.favorites.map(item=>[
        kinds[item.kind],button(item.title||kinds[item.kind],()=>openTrade(item.id,"favorite"),"link"),
        label(data.categories,item.categoryId),label(data.assets,item.assetId),node("span",money(item.amount),tone(item.kind))
    ])));
}
function searchForm() {
    const f=node("form",null,"filters");
    const q=input("query",filter.query,"search");
    q.placeholder="내용 또는 메모";
    q.maxLength=300;
    const k=select("kind",filter.kind,[["","모든 유형"],...Object.entries(kinds)]);
    const a=select("asset",filter.asset,[["","모든 자산"],...choices(data.assets)]);
    const c=select("category",filter.category,[["","모든 분류"],...choices(data.categories)]);
    const p=select("range",filter.all?"all":"month",[["all","전체 기간"],["month","선택 월"]]);
    const tag=select("tag",filter.tag,[["","모든 태그"],...choices(data.tags)]);
    const start=input("start",filter.start,"date"), end=input("end",filter.end,"date");
    const low=input("low",filter.low,"number"), high=input("high",filter.high,"number");
    for(const field of [low,high]) field.min="0";
    const submit=node("button","검색","primary");submit.type="submit";
    f.append(field("검색어",q),field("기간",p),field("유형",k),field("자산",a),field("분류",c),field("태그",tag),
        field("시작일",start),field("종료일",end),field("최소 금액",low),field("최대 금액",high),submit,
        button("초기화",()=>{filter={...defaultFilter};offset=0;refresh();}));
    f.onsubmit=e=>{
        e.preventDefault();
        if((start.value && end.value && start.value>end.value) ||
            (low.value && high.value && Number(low.value)>Number(high.value))) {
            notice("시작일·종료일 또는 금액 범위를 확인하세요.");
            return;
        }
        filter={query:q.value,kind:k.value,asset:a.value,category:c.value,tag:tag.value,all:p.value==="all",
            start:start.value,end:end.value,low:low.value,high:high.value};
        offset=0;
        refresh();
    };
    return f;
}
function pager() {
    const result=node("div",null,"actions pager");
    if(data.count<=100) return result;
    const prev=button("이전",()=>{offset-=100;refresh();});
    const next=button("다음",()=>{offset+=100;refresh();});
    prev.disabled=offset===0;
    next.disabled=offset+100>=data.count;
    result.append(prev,node("span",(offset+1)+"–"+Math.min(offset+100,data.count)+" / "+data.count),next);
    return result;
}
function tradeList() {
    if(!data.trades?.length) return emptyState("표시할 거래가 없습니다.");
    const dates=new Map(data.days.map(item=>[item.key,item]));
    const el=node("table",null,"table trade-table"), heading=el.createTHead().insertRow();
    ["시간","분류","내용","자산","금액"].forEach(title=>heading.append(node("th",title)));
    let group;
    for (const entry of data.trades) {
        if (!group || group.dataset.day!==entry.day) {
            group=el.createTBody();
            group.dataset.day=entry.day;
            const row=group.insertRow();
            row.className="date-row";
            const cell=node("th");
            cell.colSpan=5;
            cell.scope="rowgroup";
            const dateInfo=node("div",null,"date-info");
            const sum=dates.get(entry.day);
            const [year, monthNumber, dayNumber] = entry.day.split("-").map(Number);
            const weekday = new Date(Date.UTC(year, monthNumber-1, dayNumber)).getUTCDay();
            const dateLabel = node("time",null,"date-label");
            dateLabel.dateTime = entry.day;
            dateLabel.append(node("strong",dayNumber,"day-number"),
                node("span","일월화수목금토"[weekday]+"요일","day-badge weekday-"+weekday),
                node("span",year+"."+String(monthNumber).padStart(2,"0"),"muted"));
            dateInfo.append(dateLabel,node("span","수입 "+money(sum.income),"income"),
                node("span","지출 "+money(sum.expense),"expense"));
            cell.append(dateInfo);
            row.append(cell);
        }
        const row=group.insertRow();
        const category=data.categories.find(item=>item.id===entry.categoryId);
        const link=button(entry.title || kinds[entry.kind],()=>openTrade(entry.id),"link");
        link.dataset.tradeId=entry.id;
        link.setAttribute("aria-pressed","false");
        const cells=[entry.time,category ? [category.icon,category.name].filter(Boolean).join(" ") : "—",link,
            label(data.assets,entry.assetId)+(entry.destinationId ? " → "+label(data.assets,entry.destinationId) : ""),
            node("strong",money(entry.amount),tone(entry.kind))];
        for(const value of cells) {
            const cell=row.insertCell();
            if(value instanceof HTMLElement)cell.append(value);else cell.textContent=value;
        }
    }
    return el;
}
function assetGroups() {
    const section=node("div",null,"asset-groups");
    if (!data.assets.length) return emptyState("표시할 자산이 없습니다.");
    const groups=new Map();
    for (const item of data.assets) {
        if(!groups.has(item.groupId)) groups.set(item.groupId,[]);
        groups.get(item.groupId).push(item);
    }
    for (const [id, items] of groups) {
        const head=node("div",null,"group-head");
        const net=items.reduce((sum,item)=>item.deleted || !item.active ? sum : sum+BigInt(item.balance),0n);
        head.append(node("h2",data.groups.find(g=>g.id===id)?.name ?? "미지정 그룹"),node("strong","표시 자산 합계 "+money(net)));
        section.append(head,table(["자산명","상태","잔액"],items.map(item=>[
            button(item.name,()=>assetEditor(item),"link"),
            item.deleted?"보관됨":item.active?"표시":"숨김",
            node("span",money(item.balance),BigInt(item.balance)<0n?"expense":BigInt(item.balance)>0n?"income":"")
        ]),"asset-table"));
    }
    return section;
}
function budgetMeter(item) {
    const used=BigInt(item.used)*100n/BigInt(item.amount);
    const meter=node("progress");
    meter.max=100;
    meter.value=Number(used<0n?0n:used>100n?100n:used);
    meter.setAttribute("aria-label","사용률 "+used+"%");
    const box=node("div",null,"budget-progress");
    box.append(meter,node("strong",used+"%",used>100n?"expense":""));
    return box;
}
function calendar() {
    const grid=node("div",null,"calendar");
    "일 월 화 수 목 금 토".split(" ").forEach(x=>grid.append(node("span",x)));
    const dates=new Map(data.points.map(point=>[point.key,point]));
    const first=new Date(month.value+"-01T00:00:00Z");
    first.setUTCDate(first.getUTCDate()-first.getUTCDay());
    for(let index=0;index<42;index++){
        const date=first.toISOString().slice(0,10);
        const b=button("",()=>{month.value=date.slice(0,7);page="daily";day=date;offset=0;refresh();},
            date.startsWith(month.value)?"":"other");
        b.setAttribute("aria-label",date);
        if(date===data.today) b.setAttribute("aria-current","date");
        b.append(node("strong",first.getUTCDate()));
        const value=dates.get(date);
        if(value){
            if(value.income!=="0") b.append(node("small",money(value.income),"income"));
            if(value.expense!=="0") b.append(node("small",money(value.expense),"expense"));
            b.append(node("small",money(value.net)));
        }
        grid.append(b);
        first.setUTCDate(first.getUTCDate()+1);
    }
    return grid;
}
const chartColors=["#f26770","#fa9859","#f8d44d","#f7eb32","#b8e951","#78d96d","#61dfcc","#73bce3","#a587d9","#e374cd","#d861a0"];
function svgNode(tag,attrs={}) {
    const item=document.createElementNS("http://www.w3.org/2000/svg",tag);
    for(const [key,value] of Object.entries(attrs)) item.setAttribute(key,String(value));
    return item;
}
function pickStatistics(kind,key="") {
    stats.statsKind=kind;
    stats.statsGroup=key;
    offset=0;
    refresh();
}
function statisticsView() {
    const panel=node("section",null,"statistics");
    const form=node("form",null,"filters");
    const p=select("period",stats.statsPeriod,[["MONTH","월간"],["YEAR","연간"],["CUSTOM","직접 선택"]]);
    const first=input("start",stats.statsStart || data.range.first,"date",true);
    const last=input("end",stats.statsEnd || data.range.last,"date",true);
    const startLabel=field("시작일",first), endLabel=field("종료일",last);
    const apply=node("button","적용","primary");apply.type="submit";
    function rangeFields() {
        startLabel.hidden=endLabel.hidden=p.value!=="CUSTOM";
        first.disabled=last.disabled=p.value!=="CUSTOM";
    }
    p.onchange=rangeFields;rangeFields();
    form.append(field("조회 기간",p),startLabel,endLabel,apply,node("span",data.range.first+" ~ "+data.range.last,"muted"));
    form.onsubmit=event=>{
        event.preventDefault();
        if(p.value==="CUSTOM" && first.value>last.value) { notice("종료일을 시작일 이후로 지정하세요.");return; }
        stats={...stats,statsPeriod:p.value,statsStart:first.value,statsEnd:last.value,statsGroup:""};
        offset=0;
        refresh();
    };
    panel.append(form);
    const columns=node("div",null,"stats-grid");
    for(const kind of ["INCOME","EXPENSE"]) columns.append(piePanel(kind,data.groupsByKind[kind]));
    panel.append(columns,trendChart(data.series));
    if(stats.statsGroup) {
        const current=data.groupsByKind[stats.statsKind].items.find(item=>item.key===stats.statsGroup);
        const head=node("div",null,"group-head");
        head.append(node("h2",(current?.name || "선택한 분류")+" · 거래 내역"),
            button("선택 해제",()=>pickStatistics(stats.statsKind)));
        const detail=node("section",null,"stats-results");
        detail.append(head,tradeList(),pager());
        panel.append(detail);
    }
    return panel;
}
function piePanel(kind,group) {
    const section=node("section",null,"pie-panel");
    section.append(node("h2",kinds[kind],tone(kind)));
    if(!group.items.length) {
        section.append(emptyState("집계할 거래가 없습니다."));
        return section;
    }
    const content=node("div",null,"pie-content");
    if(group.pie) {
        const graph=svgNode("svg",{viewBox:"0 0 180 180","aria-hidden":"true",class:"pie-graph"});
        const total=group.items.reduce((sum,item)=>sum+BigInt(item.amount),0n);
        let cumulative=0n;
        function point(at) {
            const angle=Number(at*1000000000n/total)/1e9*2*Math.PI-Math.PI/2;
            return [90+84*Math.cos(angle),90+84*Math.sin(angle)].map(n=>n.toFixed(5)).join(" ");
        }
        group.items.forEach((item,i)=>{
            const value=BigInt(item.amount);
            if(value===0n)return;
            const fill=chartColors[i%chartColors.length];
            const shape=value===total?svgNode("circle",{cx:90,cy:90,r:84,fill}):
                svgNode("path",{d:"M 90 90 L "+point(cumulative)+" A 84 84 0 "+(value*2n>total?1:0)+" 1 "+point(cumulative+value)+" Z",fill});
            const title=svgNode("title");title.textContent=item.name+" · "+money(item.amount);
            shape.append(title);
            shape.addEventListener("click",()=>pickStatistics(kind,item.key));
            graph.append(shape);
            cumulative+=value;
        });
        content.append(graph);
    } else {
        content.append(node("p","순금액이 음수이거나 0인 경우 금액 목록으로 표시합니다.","muted"));
    }
    const list=node("ul",null,"chart-legend");
    group.items.forEach((item,i)=>{
        const active=stats.statsKind===kind && stats.statsGroup===item.key;
        const control=button("",()=>pickStatistics(kind,item.key),"legend-button");
        control.setAttribute("aria-pressed",String(active));
        const swatch=svgNode("svg",{viewBox:"0 0 12 12","aria-hidden":"true",class:"swatch"});
        swatch.append(svgNode("rect",{width:12,height:12,rx:2,fill:chartColors[i%chartColors.length]}));
        control.append(swatch,node("span",[item.icon,item.name].filter(Boolean).join(" ")),node("small",item.percent==null?"—":item.percent+"%"),
            node("strong",money(item.amount),tone(kind)));
        const li=node("li");li.append(control);list.append(li);
    });
    content.append(list);section.append(content);
    return section;
}
function trendChart(series) {
    const area=node("section",null,"trend");
    area.append(node("h2","수입·지출 추이"));
    if(!series.length)return area;
    area.append(node("p",series[0].first+" ~ "+series.at(-1).last,"muted"));
    const periodButtons=node("div",null,"trend-periods");
    const graphic=svgNode("svg",{viewBox:"0 0 640 180",role:"img","aria-label":"기간별 수입과 지출 추이"});
    const values=series.flatMap(it=>[BigInt(it.income),BigInt(it.expense)]);
    const low=values.reduce((min,n)=>n<min?n:min,0n);
    const high=values.reduce((max,n)=>n>max?n:max,0n);
    const span=high-low||1n;
    const x=i=>30+i*580/Math.max(1,series.length-1);
    const y=value=>160-Number((BigInt(value)-low)*14000n/span)/100;
    for(const mark of [low,0n,high]) graphic.append(svgNode("line",{x1:28,x2:612,y1:y(mark),y2:y(mark),class:"chart-gridline"}));
    for(const [key,klass] of [["income","income"],["expense","expense"]]){
        graphic.append(svgNode("polyline",{points:series.map((entry,i)=>x(i)+","+y(entry[key])).join(" "),class:"trend-line "+klass}));
        series.forEach((entry,i)=>{
            const dot=svgNode("circle",{cx:x(i),cy:y(entry[key]),r:4,class:"trend-dot "+klass});
            const title=svgNode("title");title.textContent=entry.label+" "+money(entry[key]);dot.append(title);graphic.append(dot);
        });
    }
    series.forEach(item=>{
        const control=button("",()=>{
            stats={...stats,statsPeriod:"CUSTOM",statsStart:item.first,statsEnd:item.last};
            offset=0;refresh();
        },"trend-label");
        control.append(node("strong",item.label),node("small",money(item.income),"income"),node("small",money(item.expense),"expense"));
        periodButtons.append(control);
    });
    area.append(graphic,periodButtons);
    return area;
}
function warnUnsavedBatch(event) {
    event.preventDefault();
    event.returnValue="";
}
function setBatchDirty(dirty) {
    if(batchDirty===dirty)return;
    batchDirty=dirty;
    if(dirty) window.addEventListener("beforeunload",warnUnsavedBatch);
    else window.removeEventListener("beforeunload",warnUnsavedBatch);
}
function clearBatch() {
    batchRows=[];
    setBatchDirty(false);
}
function draftRow(previous) {
    const row={id:uuid(),day:data.today,time:new Date().toTimeString().slice(0,5),kind:"EXPENSE",
        categoryId:"",assetId:"",destinationId:"",title:"",amount:"",memo:""};
    if(previous) {
        if(batchDefaults.holdDay) row.day=previous.day;
        if(batchDefaults.holdAsset) row.assetId=previous.assetId;
        if(batchDefaults.repeat) {
            row.kind=previous.kind;
            row.categoryId=previous.categoryId;
            row.destinationId=batchDefaults.holdAsset?previous.destinationId:"";
            row.title=previous.title;
            row.memo=previous.memo;
        }
    }
    return row;
}
function showTitleSuggestions(control, onChange) {
    const holder=node("div",null,"suggest-field");
    const list=node("ul",null,"suggest-list");
    const id="titles-"+uuid();
    let index=-1,titles=[],timer,revision=0;
    list.id=id;
    list.hidden=true;
    list.setAttribute("role","listbox");
    control.autocomplete="off";
    control.setAttribute("role","combobox");
    control.setAttribute("aria-autocomplete","list");
    control.setAttribute("aria-controls",id);
    control.setAttribute("aria-expanded","false");
    function hide() {
        index=-1;
        list.hidden=true;
        control.setAttribute("aria-expanded","false");
        control.removeAttribute("aria-activedescendant");
    }
    function choose(title) {
        control.value=title;
        revision++;
        onChange(title);
        hide();
    }
    function paint() {
        list.replaceChildren(...titles.map((title,i)=>{
            const option=node("li",title);
            option.id=id+"-"+i;
            option.setAttribute("role","option");
            option.setAttribute("aria-selected",String(i===index));
            option.onpointerdown=event=>event.preventDefault();
            option.onclick=()=>choose(title);
            return option;
        }));
        list.hidden=titles.length===0;
        control.setAttribute("aria-expanded",String(!list.hidden));
        if(index>=0) control.setAttribute("aria-activedescendant",id+"-"+index);
        else control.removeAttribute("aria-activedescendant");
    }
    function queue() {
        clearTimeout(timer);
        const token=++revision,query=control.value.trim();
        hide();
        if(!query)return;
        timer=setTimeout(async()=>{
            try {
                const result=await request("suggestions",{query});
                if(token!==revision || document.activeElement!==control)return;
                titles=result.titles.filter(title=>title!==control.value);
                paint();
            } catch(_) { if(token===revision)hide(); }
        },180);
    }
    control.addEventListener("input",event=>{if(!event.isComposing)queue();});
    control.addEventListener("compositionend",queue);
    control.addEventListener("blur",()=>{revision++;clearTimeout(timer);hide();});
    control.addEventListener("keydown",event=>{
        if(event.isComposing || event.keyCode===229 || list.hidden)return;
        if(["ArrowDown","ArrowUp","Escape"].includes(event.key)) {
            event.preventDefault();
            event.stopPropagation();
            if(event.key==="Escape"){hide();return;}
            index=(index+(event.key==="ArrowDown"?1:index<0?0:-1)+titles.length)%titles.length;
            paint();
        } else if(event.key==="Enter" && index>=0){
            event.preventDefault();
            event.stopPropagation();
            choose(titles[index]);
        }
    });
    holder.append(control,list);
    return holder;
}
function batchEditor() {
    const section=node("section",null,"batch");
    const toolbar=node("div",null,"actions batch-options");
    const feedback=node("p",null,"batch-feedback");
    feedback.setAttribute("role","status");
    const controls=node("div",null,"actions batch-footer");
    const form=node("form",null,"batch-form");
    const grid=node("table",null,"table batch-table");
    const header=grid.createTHead().insertRow();
    ["행","날짜","유형","분류","자산","내용","금액","메모","작업"].forEach(label=>header.append(node("th",label)));
    const body=grid.createTBody();
    const scrolling=node("div",null,"batch-scroll");
    scrolling.append(grid);
    if(!batchRows.length)batchRows.push(draftRow());
    for(const [key,label] of [["holdDay","이전 날짜 유지"],["holdAsset","이전 자산 유지"],["repeat","유형·분류·내용·메모 이어쓰기"]]){
        const toggle=check(key,batchDefaults[key]);
        toggle.onchange=()=>{batchDefaults[key]=toggle.checked;};
        toolbar.append(field(label,toggle,"batch-option"));
    }
    const totalsBox=node("div",null,"batch-total");
    const addRowButton=button("＋ 행 추가",()=>appendRow());
    const save=button("일괄 저장",saveRows,"primary");
    const reset=button("초안 비우기",async ()=>{
        if(!batchDirty || await confirmAction("작성 중인 거래를 모두 지울까요?")){
            clearBatch();
            batchRows.push(draftRow());
            paintRows();
            feedback.textContent="";
        }
    });
    controls.append(totalsBox,addRowButton,reset,save);
    form.append(scrolling,controls,feedback);
    function updateTotals(){
        const values={INCOME:0n,EXPENSE:0n,TRANSFER:0n};
        for(const row of batchRows) {
            if(/^-?[0-9]{1,15}$/.test(row.amount))values[row.kind]+=BigInt(row.amount);
        }
        totalsBox.replaceChildren(node("strong",batchRows.length+"행"),
            node("span","수입 "+money(values.INCOME),"income"),node("span","지출 "+money(values.EXPENSE),"expense"),
            node("span","이체 "+money(values.TRANSFER)),node("span","합계 "+money(values.INCOME-values.EXPENSE)));
        addRowButton.disabled=batchRows.length>=50 || saving;
        save.disabled=saving || !batchDirty;
        reset.disabled=saving || !batchDirty;
    }
    function appendRow() {
        if(saving || batchRows.length>=50)return;
        const next=draftRow(batchRows.at(-1));
        batchRows.push(next);
        setBatchDirty(true);
        paintRow(next);
        updateTotals();
        body.lastElementChild.querySelector("[data-cell]").focus();
    }
    function changed(row,key,value) {
        row[key]=value;
        setBatchDirty(true);
        updateTotals();
    }
    function paintRows(){
        body.replaceChildren();
        batchRows.forEach(paintRow);
        updateTotals();
    }
    function paintRow(entry) {
        const pos=batchRows.indexOf(entry)+1;
        const row=body.insertRow();
        const order=node("th",pos);order.scope="row";row.append(order);
        const day=input("day",entry.day,"date",true);
        const type=select("kind",entry.kind,Object.entries(kinds));
        const category=select("categoryId",entry.categoryId,[]);
        const visibleAssets=choices(data.assets.filter(item=>item.active && !item.deleted));
        const source=select("assetId",entry.assetId,[["","선택"],...visibleAssets]);source.required=true;
        const target=select("destinationId",entry.destinationId,[["","입금 자산"],...visibleAssets]);
        const asset=node("div",null,"batch-assets");asset.append(source,target);
        const title=input("title",entry.title);title.maxLength=300;
        const amount=input("amount",entry.amount,"text",true);amount.inputMode="decimal";amount.pattern="-?[0-9]{1,15}";
        const memo=input("memo",entry.memo);memo.maxLength=4000;
        function configure() {
            const transfer=entry.kind==="TRANSFER";
            const available=data.categories.filter(item=>item.kind===entry.kind && item.active);
            category.replaceChildren(...[["","선택"],...choices(available)].map(([id,name])=>{
                const option=node("option",name);option.value=id;return option;
            }));
            category.value=entry.categoryId;
            if(category.selectedIndex<0){category.value="";entry.categoryId="";}
            category.required=!transfer;category.disabled=transfer;
            target.hidden=!transfer;target.disabled=!transfer;target.required=transfer;
        }
        for (const [control,label] of [[day,"날짜"],[type,"거래 유형"],[category,"분류"],[source,"자산"],[target,"입금 자산"],
            [title,"내용"],[amount,"금액"],[memo,"메모"]]) {
            control.dataset.cell="";
            control.setAttribute("aria-label",pos+"행 "+label);
            control.addEventListener("input",()=>changed(entry,control.name,control.value));
        }
        type.addEventListener("change",()=>{changed(entry,"kind",type.value);configure();});
        configure();
        const autocomplete=showTitleSuggestions(title,value=>changed(entry,"title",value));
        const remove=button("삭제",()=>{
            if(saving)return;
            batchRows=batchRows.filter(item=>item!==entry);
            if(!batchRows.length) {
                batchRows.push(draftRow());
                setBatchDirty(false);
            } else setBatchDirty(true);
            paintRows();
            body.rows[Math.min(pos-1,body.rows.length-1)].querySelector("[data-cell]").focus();
        },"danger");
        remove.setAttribute("aria-label",pos+"행 삭제");
        for(const control of [day,type,category,asset,autocomplete,amount,memo,remove])row.insertCell().append(control);
    }
    body.addEventListener("keydown",event=>{
        if(event.key!=="Enter" || event.defaultPrevented || event.isComposing || event.keyCode===229 ||
            !event.target.hasAttribute("data-cell") || event.target.tagName==="SELECT")return;
        event.preventDefault();
        const cells=Array.from(body.querySelectorAll("[data-cell]:not(:disabled)"));
        const current=cells.indexOf(event.target);
        const next=cells[current+(event.shiftKey?-1:1)];
        if(next)next.focus();
        else if(!event.shiftKey)appendRow();
    });
    form.addEventListener("submit",event=>event.preventDefault());
    async function saveRows(){
        if(saving || !batchDirty || !form.reportValidity())return;
        const payload={rows:batchRows};
        if(new TextEncoder().encode(JSON.stringify(payload)).length>32768) {
            feedback.textContent="입력 분량이 너무 큽니다. 일부 행이나 메모를 줄여 다시 시도하세요.";
            return;
        }
        saving=true;
        const enabled=Array.from(section.querySelectorAll("button,input,select")).filter(control=>!control.disabled);
        enabled.forEach(control=>control.disabled=true);
        feedback.textContent="전체 행을 검증하고 있습니다.";
        try {
            const written=await request("batch",payload);
            clearBatch();
            if(page==="batch" && !$("workspace").hidden) {
                batchRows.push(draftRow());
                paintRows();
                feedback.textContent=written.alreadySaved ? "이미 저장된 "+written.count+"행을 확인했습니다." :
                    written.count+"행을 휴대폰에 저장했습니다.";
            }
        } catch(error) { feedback.textContent=error.message; }
        finally {
            saving=false;
            enabled.forEach(control=>control.disabled=false);
            updateTotals();
        }
    }
    section.append(node("p","Tab과 Shift+Tab으로 이동하고, 입력칸에서 Enter로 다음 칸으로 이동합니다. 분류와 자산 선택에는 기본 키보드 동작을 사용합니다.","muted"),toolbar,form);
    paintRows();
    return section;
}

function input(name,value,type="text",required=false) {
    const field=node("input");
    field.name=name;field.type=type;field.value=value??"";field.required=required;
    return field;
}
function textarea(name,value,max) {
    const element=node("textarea");
    element.name=name;element.value=value??"";element.maxLength=max;
    return element;
}
function select(name,value,options) {
    const field=node("select");field.name=name;
    for(const [id,title] of options){const option=node("option",title);option.value=id;field.append(option);}
    field.value=value??"";
    return field;
}
function choices(items){return items.map(o=>[o.id,o.name]);}
function field(title,control,cls) {
    const lab=node("label",null,cls);lab.append(node("span",title),control);return lab;
}
function check(name,value){
    const field=input(name,"","checkbox");field.checked=Boolean(value);return field;
}
function editor(title,kind,item,fields,extra=[]) {
    $("detail-title").textContent=title;
    $("close-detail").hidden=false;
    const form=node("form",null,"form");
    const actions=node("div",null,"actions");
    const save=node("button","저장","primary");save.type="submit";
    actions.append(save,...extra);
    form.append(...fields,actions);
    form.onsubmit=e=>{
        e.preventDefault();
        const details=Object.fromEntries(new FormData(form));
        for(const checkbox of form.querySelectorAll("input[type=checkbox]"))details[checkbox.name]=checkbox.checked;
        const tags=form.elements.tagIds;
        if(tags) details.tagIds=Array.from(tags.selectedOptions,o=>o.value);
        write({action:kind,id:item.id,stamp:item.stamp,copyFrom:item.copyFrom,copyStamp:item.copyStamp,...details});
    };
    $("detail").replaceChildren(form);
    $("inspector").scrollTop=0;
    form.querySelector("input,select,textarea")?.focus({preventScroll:true});
}
async function write(payload,confirmation) {
    if(saving) return;
    if(confirmation && !await confirmAction(confirmation)) return;
    if(saving) return;
    saving=true;
    $("detail").querySelectorAll("button").forEach(btn=>btn.disabled=true);
    try {
        await request("write",payload);
        closeEditor();
        await refresh();
        notice("휴대폰에 저장했습니다.");
    } catch(e) { notice(e.message); }
    finally { saving=false;$("detail").querySelectorAll("button").forEach(btn=>btn.disabled=false); }
}
async function openTrade(id,mode="edit") {
    if(saving) return;
    const version=++detailSerial;
    try {
        const entry=await request("draft",{id,mode});
        if(version===detailSerial) {
            if(mode==="edit") document.querySelectorAll(".trade-table button[data-trade-id]").forEach(b=>
                b.setAttribute("aria-pressed",String(b.dataset.tradeId===id)));
            tradeEditor(entry,mode);
        }
    } catch(e) { notice(e.message); }
}
function tradeEditor(item,mode="edit") {
    const kind=select("kind",item.kind,Object.entries(kinds));
    const assetIds=choices(data.assets.filter(a=>a.active && !a.deleted || [item.assetId,item.destinationId].includes(a.id)));
    const asset=select("assetId",item.assetId,[["","선택"],...assetIds]);asset.required=true;
    const destination=select("destinationId",item.destinationId,[["","선택"],...assetIds]);
    const category=select("categoryId",item.categoryId,[]);
    const destLabel=field("입금 자산",destination), catLabel=field("분류",category);
    const fee=input("feeAmount",item.feeAmount);fee.inputMode="numeric";
    const feeLabel=field("이체 수수료",fee);
    function update(initial){
        const transfer=kind.value==="TRANSFER";
        const keep=initial?item.categoryId:category.value;
        category.replaceChildren(...[["","선택"],...choices(data.categories.filter(c=>c.kind===kind.value && (c.active || c.id===item.categoryId)))].map(([id,title])=>{
            const option=node("option",title);option.value=id;return option;
        }));
        category.value=keep??"";
        if(category.selectedIndex<0)category.value="";
        destination.disabled=!transfer;destination.required=transfer;destLabel.hidden=!transfer;
        category.disabled=transfer;category.required=!transfer;catLabel.hidden=transfer;
        fee.disabled=!transfer;feeLabel.hidden=!transfer;
    }
    kind.onchange=()=>update(false);update(true);
    const amount=input("amount",item.amount,"text",true);
    amount.inputMode="decimal";amount.pattern="-?[0-9]{1,15}";
    const title=input("title",item.title);title.maxLength=300;
    const tags=select("tagIds","",choices(data.tags.filter(t=>t.active || item.tagIds?.includes(t.id))));
    tags.multiple=true;for(const option of tags.options) option.selected=item.tagIds?.includes(option.value);
    const extra=[];
    if(item.stamp){
        extra.push(button("복사",()=>openTrade(item.id,"copy")),button("자주사용 등록",()=>write({
            action:"favoriteOn",id:item.id,stamp:item.stamp
        })),button("삭제",()=>write({action:"deleteTrade",id:item.id,stamp:item.stamp},"이 거래를 삭제할까요?"),"danger"));
    }
    if(item.favoriteId) extra.push(button("등록 해제",()=>write({
        action:"favoriteOff",id:item.favoriteId
    },"자주사용 등록을 해제할까요?"),"danger"));
    const fields=[field("유형",kind),field("날짜",input("day",item.day,"date",true)),
        field("시간",input("time",item.time,"time",true)),field("금액",amount),field("자산 / 출금 자산",asset),destLabel,
        catLabel,feeLabel,field("내용",title),field("태그",tags),field("메모",textarea("memo",item.memo,4000))];
    if(item.photoCount) fields.push(node("p","첨부 사진 "+item.photoCount+"개 · 휴대폰에서 확인","muted"));
    if(mode==="favorite") fields.push(node("p","저장하면 새 거래가 추가됩니다.","muted"));
    editor(item.stamp?"거래 상세":"거래 입력","trade",item,fields,extra);
}
function assetEditor(item) {
    const value=item??{id:uuid(),active:true,include:true};
    if(value.deleted){
        $("detail-title").textContent=value.name;$("close-detail").hidden=false;
        $("detail").replaceChildren(node("p","보관된 자산입니다. 거래 기록은 보존됩니다.","muted"),
            button("복구",()=>write({action:"restoreAsset",id:value.id,stamp:value.stamp})));
        return;
    }
    const groups=select("groupId",value.groupId,choices(data.groups.filter(g=>!value.kind || value.kind===g.kind)));
    groups.required=true;
    const name=input("name",value.name,"text",true);name.maxLength=36;
    const target=input("target","","text");target.inputMode="decimal";target.pattern="-?[0-9]{1,15}";
    editor(item?"자산 정보":"자산 추가","asset",value,[
        field("그룹",groups),field("이름",name),field(item?"잔액 조정 (현재 "+money(item.balance)+")":"초기 잔액",target),
        field("메모",textarea("memo",value.memo,1000)),field("목록 표시",check("active",value.active),"check"),
        field("순자산에 반영",check("include",value.include),"check")
    ],item?[button("자산 보관",()=>write({action:"archiveAsset",id:item.id,stamp:item.stamp},"거래를 보존한 채 자산을 보관할까요?"),"danger")]:[]);
}
function budgetEditor(item) {
    const value=item??{id:uuid()};
    const categories=select("categoryId",value.categoryId,[["","전체 예산"],...choices(data.categories.filter(
        c=>c.kind==="EXPENSE" && (c.active || c.id===value.categoryId)))]);
    const amount=input("amount",value.amount,"text",true);amount.pattern="[0-9]{1,15}";amount.inputMode="numeric";
    editor(item?"예산 상세":"예산 추가","budget",value,[field("분류",categories),field("월 예산",amount)],
        item?[button("삭제",()=>write({action:"deleteBudget",id:item.id,stamp:item.stamp},"예산을 삭제할까요?"),"danger")]:[]);
}
function memoEditor(item) {
    const value=item??{id:uuid(),day:data.today,color:"DEFAULT",pinned:false};
    const title=input("title",value.title);title.maxLength=300;
    editor(item?"메모 상세":"메모 추가","memo",value,[field("날짜",input("day",value.day,"date",true)),
        field("제목",title),field("메모",textarea("body",value.body,8000)),field("색상",select("color",value.color,Object.entries(colors))),
        field("상단 고정",check("pinned",value.pinned),"check")],
        item?[button("삭제",()=>write({action:"deleteMemo",id:item.id,stamp:item.stamp},"메모를 삭제할까요?"),"danger")]:[]);
}
function preference(key, fallback) {
    try { return localStorage.getItem("moneynote-"+key)||fallback; } catch(_) { return fallback; }
}
function applyPreference(key,value) {
    root.dataset[key]=value;
    try { localStorage.setItem("moneynote-"+key,value); } catch(_) { /* Browser storage may be disabled. */ }
}
function settings(){
    const area=node("div",null,"form");
    const theme=select("theme",root.dataset.theme,[["system","시스템 설정"],["light","라이트"],["dark","다크"]]);
    const density=select("density",root.dataset.density,[["normal","기본"],["compact","촘촘하게"]]);
    theme.onchange=()=>applyPreference("theme",theme.value);
    density.onchange=()=>applyPreference("density",density.value);
    area.append(field("테마",theme),field("목록 간격",density));
    $("view").replaceChildren(area);
}
applyPreference("theme",preference("theme","system"));
applyPreference("density",preference("density","normal"));
request("session").then(connected).catch(()=>{if($("pairing").hidden)disconnect();});

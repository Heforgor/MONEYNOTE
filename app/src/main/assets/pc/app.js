"use strict";
const $ = id => document.getElementById(id);
const root = document.documentElement;
const views = Object.entries({daily:"일일",calendar:"달력",year:"월별",favorites:"자주사용",search:"검색·필터",stats:"통계",assets:"자산",budgets:"예산",memos:"메모",settings:"화면 설정"});
const kinds = {INCOME:"수입",EXPENSE:"지출",TRANSFER:"이체"};
const colors = {DEFAULT:"기본",ROSE:"로즈",SAND:"샌드",MINT:"민트",BLUE:"파랑"};
let page = "daily", data, offset = 0, day = "", serial = 0, detailSerial = 0, saving = false;
let filter = {query:"",kind:"",asset:"",category:"",all:true};
const month = $("month");
const today = new Date();
month.value = today.getFullYear() + "-" + String(today.getMonth()+1).padStart(2,"0");

function node(tag, text, cls) {
    const result = document.createElement(tag);
    if (text !== undefined && text !== null) result.textContent = text;
    if (cls) result.className = cls;
    return result;
}
function button(title, action, cls) {
    const b = node("button", title, cls);
    b.type = "button";
    b.addEventListener("click", action);
    return b;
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

function closeEditor() {
    detailSerial++;
    $("detail-title").textContent="거래 상세";
    $("detail").replaceChildren(node("p","거래를 선택하거나 새 거래를 추가하세요.","muted"));
    $("close-detail").hidden=true;
}
function changePage(view) {
    page=view;
    data=undefined;
    offset=0;
    day="";
    closeEditor();
    refresh();
}
function move(delta) {
    const [year,m]=month.value.split("-").map(Number);
    const target=new Date(Date.UTC(year,m-1+delta*(page==="year"?12:1),1));
    if (!Number.isFinite(target.valueOf())) return;
    month.value=target.toISOString().slice(0,7);
    day="";
    offset=0;
    refresh();
}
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
    if (event.key==="Escape" && !saving && !$("close-detail").hidden) closeEditor();
});
async function refresh() {
    const version=++serial;
    notice();
    $("title").textContent=views.find(([key])=>key===page)[1];
    $("nav").replaceChildren(...views.map(([key,title])=>{
        const b=button(title,()=>changePage(key));
        if (key===page) b.setAttribute("aria-current","page");
        return b;
    }));
    $("period").hidden=page==="settings" || page==="favorites" || page==="assets";
    $("add").hidden=["settings","favorites","stats"].includes(page);
    $("add").textContent=["assets","budgets","memos"].includes(page) ? "＋ "+({assets:"자산",budgets:"예산",memos:"메모"}[page])+" 추가" : "＋ 거래 추가";
    if (page==="settings") { settings(); return; }
    try {
        const value=await request("state", {view:page,month:month.value,offset,day,...filter});
        if (version!==serial) return;
        data=value;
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
function table(headers, rows) {
    if (!rows.length) return node("p","표시할 내역이 없습니다.","no-funds");
    const el=node("table",null,"table"), head=el.createTHead().insertRow();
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
        area.append(table(["날짜","내용","분류","자산","금액"],data.trades.map(t=>[
            t.day+" "+t.time,
            button(t.title || kinds[t.kind],()=>openTrade(t.id),"link"),
            label(data.categories,t.categoryId),
            label(data.assets,t.assetId)+(t.destinationId ? " → "+label(data.assets,t.destinationId) : ""),
            node("span",money(t.amount),tone(t.kind))
        ])));
        if (data.count>100) {
            const pager=node("div",null,"actions");
            const prev=button("이전",()=>{offset-=100;refresh();});
            const next=button("다음",()=>{offset+=100;refresh();});
            prev.disabled=offset===0;
            next.disabled=offset+100>=data.count;
            pager.append(prev,node("span",(offset+1)+"–"+Math.min(offset+100,data.count)+" / "+data.count),next);
            area.append(pager);
        }
    }
    if(page==="calendar") area.append(calendar());
    if(page==="year") area.append(table(["월","수입","지출","합계"],data.points.map(row=>[
        button(row.key,()=>{month.value=row.key;changePage("daily");},"link"),money(row.income),money(row.expense),money(row.net)
    ])));
    if(page==="stats") area.append(chart());
    if(page==="assets") {
        area.append(summary(data.assetTotals,["자산","부채","순자산"],["assets","debt","net"]));
        area.append(table(["종류","자산명","상태","잔액"],data.assets.map(item=>[
            label(data.groups,item.groupId),button(item.name,()=>assetEditor(item),"link"),
            item.deleted?"보관됨":item.active?"표시":"숨김",money(item.balance)
        ])));
    }
    if(page==="budgets") area.append(table(["분류","설정 금액","사용","잔액"],data.budgets.map(item=>[
        button(item.categoryId?label(data.categories,item.categoryId):"전체 예산",()=>budgetEditor(item),"link"),
        money(item.amount),money(item.used),money(item.remaining)
    ])));
    if(page==="memos") area.append(table(["날짜","메모","색상"],data.memos.map(item=>[
        item.day,button((item.pinned?"고정 · ":"")+(item.title||item.body.slice(0,75)),()=>memoEditor(item),"link"),colors[item.color]
    ])));
    if(page==="favorites") area.append(table(["종류","내용","분류","자산","금액"],data.favorites.map(item=>[
        kinds[item.kind],button(item.title||kinds[item.kind],()=>openTrade(item.id,"favorite"),"link"),
        label(data.categories,item.categoryId),label(data.assets,item.assetId),node("span",money(item.amount),tone(item.kind))
    ])));
}
function searchForm() {
    const f=node("form",null,"filters");
    const q=input("query",filter.query,"search");q.placeholder="내용 또는 메모";q.maxLength=300;
    q.setAttribute("aria-label","검색어");
    const k=select("kind",filter.kind,[["","모든 유형"],...Object.entries(kinds)]);
    const a=select("asset",filter.asset,[["","모든 자산"],...choices(data.assets)]);
    const c=select("category",filter.category,[["","모든 분류"],...choices(data.categories)]);
    const p=select("range",filter.all?"all":"month",[["all","전체 기간"],["month","선택 월"]]);
    [[k,"거래 유형"],[a,"자산"],[c,"분류"],[p,"기간"]].forEach(([n,name])=>n.setAttribute("aria-label",name));
    const submit=node("button","검색","primary");submit.type="submit";
    f.append(q,k,a,c,p,submit);
    f.onsubmit=e=>{e.preventDefault();filter={query:q.value,kind:k.value,asset:a.value,category:c.value,all:p.value==="all"};offset=0;refresh();};
    [k,a,c,p].forEach(item=>item.onchange=()=>f.requestSubmit());
    return f;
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
function chart() {
    if(!data.points.length) return node("p","집계할 거래가 없습니다.","no-funds");
    const panel=node("div",null,"chart");
    for(const kind of ["INCOME","EXPENSE"]){
        panel.append(node("h2",kinds[kind],tone(kind)));
        const rows=data.points.filter(it=>it.kind===kind).sort((a,b)=>Number(BigInt(b.amount)-BigInt(a.amount)));
        const magnitude=n=>n<0n?-n:n;
        const max=rows.reduce((m,it)=>{const n=magnitude(BigInt(it.amount));return n>m?n:m;},1n);
        for(const item of rows){
            const row=node("div",null,"barrow");
            const info=node("div",null,"barline");info.append(node("span",item.name),node("strong",money(item.amount),tone(kind)));
            const meter=node("progress",null,tone(kind));meter.max=1000;
            meter.value=Number(magnitude(BigInt(item.amount))*1000n/max);
            meter.setAttribute("aria-label",item.name+" "+money(item.amount));
            row.append(info,meter);panel.append(row);
        }
    }
    return panel;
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
    if(saving || (confirmation && !confirm(confirmation))) return;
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
        if(version===detailSerial) tradeEditor(entry,mode);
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

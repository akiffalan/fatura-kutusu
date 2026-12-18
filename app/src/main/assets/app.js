(function(){
"use strict";
var MONTHS=["Ocak","Şubat","Mart","Nisan","Mayıs","Haziran","Temmuz","Ağustos","Eylül","Ekim","Kasım","Aralık"];
var CAT_COLORS={"Doğalgaz":"#f08a24","Elektrik":"#e5ac00","Su":"#2f9be8","Telefon":"#8a5cf6","İnternet":"#14a38b","Diğer":"#7b8194"};
var EXTRA=["#e0527a","#3d4eeb","#c2671d","#0e8fa8","#6a8f1f","#b0469c"];
var $=function(id){return document.getElementById(id)};
function esc(s){return String(s==null?"":s).replace(/[&<>"']/g,function(c){return {"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"}[c]})}

var DEMO=!window.Native;
var N=window.Native||mockNative();
var db={records:[],settings:{cats:[],exported:{},remind:true}};
var now=new Date();
var ym={y:now.getFullYear(),m:now.getMonth()};
var closeHook=null;

function load(json){try{db=JSON.parse(json||N.data())}catch(e){}
  db.records=db.records||[];db.settings=db.settings||{};
  db.settings.cats=db.settings.cats&&db.settings.cats.length?db.settings.cats:["Diğer"];
  db.settings.exported=db.settings.exported||{};}
function key(y,m){return y+"-"+String(m+1).padStart(2,"0")}
function label(k){var p=k.split("-");return MONTHS[+p[1]-1]+" "+p[0]}
function shift(k,d){var p=k.split("-"),t=new Date(+p[0],+p[1]-1+d,1);return key(t.getFullYear(),t.getMonth())}
function curKey(){return key(ym.y,ym.m)}
function todayKey(){var t=new Date();return key(t.getFullYear(),t.getMonth())}
function money(v){return Number(v).toLocaleString("tr-TR",{minimumFractionDigits:2,maximumFractionDigits:2})+" TL"}
function parseAmount(s){s=String(s||"").trim().replace(/\s|TL|₺/gi,"");if(!s)return null;
  if(s.indexOf(",")!==-1)s=s.replace(/\./g,"").replace(",",".");
  var v=parseFloat(s);return isFinite(v)&&v>=0?Math.round(v*100)/100:null}
function color(cat){if(CAT_COLORS[cat])return CAT_COLORS[cat];var i=db.settings.cats.indexOf(cat);return EXTRA[(i<0?0:i)%EXTRA.length]}
function img(kind,f){return f.indexOf("data:")===0?f:"/"+kind+"/"+encodeURIComponent(f)}
function monthRecords(k){return db.records.filter(function(r){return r.month===k}).sort(function(a,b){
  var ca=db.settings.cats.indexOf(a.cat),cb=db.settings.cats.indexOf(b.cat);return ca-cb||a.addedAt-b.addedAt})}
var toastTimer=0;
function toast(msg,keep){var t=$("toast");t.textContent=msg;t.hidden=!msg;clearTimeout(toastTimer);if(msg&&!keep)toastTimer=setTimeout(function(){t.hidden=true},2600)}

/* ---------- ana ekran ---------- */
function render(){
  var k=curKey(),recs=monthRecords(k);
  $("monthName").textContent=label(k);
  var total=0,priced=0,by={};
  recs.forEach(function(r){var c=by[r.cat]||(by[r.cat]={n:0,sum:0,priced:0});c.n++;
    if(typeof r.amount==="number"){total+=r.amount;priced++;c.sum+=r.amount;c.priced++}});
  $("slip").hidden=!recs.length;
  $("sumCount").textContent=recs.length+" fatura";
  $("sumTotal").textContent=priced?money(total):"";
  $("lines").innerHTML=db.settings.cats.concat(Object.keys(by).filter(function(c){return db.settings.cats.indexOf(c)===-1})).filter(function(c){return by[c]}).map(function(c){
    return '<li><span class="nm"><span class="dot" style="background:'+esc(color(c))+'"></span><span>'+esc(c)+'</span></span>'
      +(by[c].n>1?'<span class="ct">×'+by[c].n+'</span>':'')+'<span class="lead"></span><span class="am">'+(by[c].priced?esc(money(by[c].sum)):'<span class="muted">—</span>')+'</span></li>'}).join("");
  var ex=db.settings.exported[k];
  $("sent").hidden=!ex;
  if(ex)$("sent").textContent=new Date(ex).toLocaleDateString("tr-TR",{day:"numeric",month:"long"})+" · gönderildi";
  $("demo").hidden=!DEMO;
  $("grid").innerHTML=recs.map(function(r){
    return '<button class="card" type="button" data-id="'+esc(r.id)+'"><div class="ph"><img alt="" loading="lazy" src="'+esc(img("thumb",r.file))+'"></div><div class="meta">'
      +'<div class="cat"><span class="dot" style="background:'+esc(color(r.cat))+'"></span><span>'+esc(r.cat)+'</span></div>'
      +'<div class="sub"><span class="amt">'+(typeof r.amount==="number"?esc(money(r.amount)):'<span class="muted">Tutar yok</span>')+'</span>'
      +(r.note?'<span class="note">'+esc(r.note)+'</span>':'')+'</div></div></button>'}).join("");
  $("grid").hidden=!recs.length;
  $("empty").hidden=!!recs.length;
  $("emptyTitle").textContent=db.records.length?label(k)+" için fatura yok":"İlk faturanı ekle";
  $("openExport").disabled=!recs.length;
}
$("grid").onclick=function(e){var c=e.target.closest(".card");if(!c)return;
  var r=db.records.filter(function(x){return x.id===c.dataset.id})[0];if(r)openDetail(r)};
$("prevM").onclick=function(){ym.m--;if(ym.m<0){ym.m=11;ym.y--}render();window.scrollTo(0,0)};
$("nextM").onclick=function(){ym.m++;if(ym.m>11){ym.m=0;ym.y++}render();window.scrollTo(0,0)};

/* ---------- alttan açılan sayfa ----------
   Parmak ekrandayken sayfa parmağı birebir izler; bırakınca geçiş tamamlar.
   Uzaklık ya da hız eşiği aşılırsa kapanır, aşılmazsa hızla yerine döner. */
var shade=$("shade"),sheet=$("sheet"),dim=$("dim"),body=$("sheetBody");
var sheetOpen=false,hideTimer=0;
function openSheet(html,onClose){
  body.innerHTML=html;body.scrollTop=0;closeHook=onClose||null;
  if(sheetOpen)return;
  sheetOpen=true;clearTimeout(hideTimer);
  shade.hidden=false;shade.classList.remove("snap","drag");sheet.style.transform="";dim.style.opacity="";
  sheet.getBoundingClientRect();           // başlangıç konumunu uygula, sonra geçişi başlat
  shade.classList.add("open");
}
function closeSheet(){
  if(!sheetOpen)return;
  sheetOpen=false;shade.classList.remove("open","drag");sheet.style.transform="";dim.style.opacity="";
  if(document.activeElement&&document.activeElement.blur)document.activeElement.blur();
  var h=closeHook;closeHook=null;if(h)h();
  clearTimeout(hideTimer);
  hideTimer=setTimeout(function(){if(!sheetOpen){shade.hidden=true;shade.classList.remove("snap");body.innerHTML=""}},520);
}
dim.onclick=closeSheet;
window.onBack=function(){if(!$("viewer").hidden){$("viewer").hidden=true;return true}if(sheetOpen){closeSheet();return true}return false};
(function(){
  var g=$("grab"),startY=0,base=0,h=1,lastY=0,lastT=0,vel=0,active=false;
  function currentY(){var m=new DOMMatrixReadOnly(getComputedStyle(sheet).transform);return m.m42||0}
  g.addEventListener("pointerdown",function(e){
    if(!sheetOpen)return;
    active=true;base=currentY();startY=e.clientY;lastY=e.clientY;lastT=e.timeStamp;vel=0;h=sheet.offsetHeight||1;
    shade.classList.remove("snap");shade.classList.add("drag");sheet.style.transform="translateY("+base+"px)";
    g.setPointerCapture(e.pointerId);
  });
  g.addEventListener("pointermove",function(e){
    if(!active)return;
    var y=base+(e.clientY-startY);
    if(y<0)y=y*0.2;                         // yukarı doğru esneme: sert durmak yerine direnç
    sheet.style.transform="translateY("+y+"px)";
    dim.style.opacity=String(Math.max(0,Math.min(1,1-y/h)));
    var dt=e.timeStamp-lastT;if(dt>0){vel=(e.clientY-lastY)/dt;lastY=e.clientY;lastT=e.timeStamp}
  });
  function end(e){
    if(!active)return;active=false;
    var y=base+(e.clientY-startY);
    shade.classList.remove("drag");
    if(y>h*0.35||vel>0.5){closeSheet()}
    else{shade.classList.add("snap");sheet.style.transform="";dim.style.opacity=""}
  }
  g.addEventListener("pointerup",end);g.addEventListener("pointercancel",end);
})();
$("viewerClose").onclick=function(){$("viewer").hidden=true};
function viewImage(src){$("viewerImg").src=src;$("viewer").hidden=false;$("viewer").scrollTop=0}
function buzz(){try{if(N.haptic)N.haptic()}catch(e){}}

/* Tür ve ay seçimi ile tutar ve not alanları: yeni fatura ve düzenleme sayfalarında ortak. */
function formHtml(st){
  var months=[shift(todayKey(),-1),todayKey()];if(months.indexOf(st.month)===-1)months.unshift(st.month);
  return '<div class="field"><span class="lbl">Tür</span><div class="chips" id="fCats">'
    +db.settings.cats.map(function(c){return '<button type="button" class="chip" data-cat="'+esc(c)+'" aria-pressed="'+(c===st.cat)+'"><span class="dot" style="background:'+esc(color(c))+'"></span>'+esc(c)+'</button>'}).join("")
    +'<button type="button" class="chip add" id="fNewCat">+ Yeni tür</button></div>'
    +'<div id="fNewBox" hidden style="display:flex;gap:8px"><input type="text" id="fNewName" placeholder="Örn. Aidat" maxlength="24" style="flex:1;border:1px solid var(--line);background:var(--bg);border-radius:14px;padding:0 14px;height:48px;min-width:0"><button type="button" class="btn" id="fNewOk" style="min-height:48px">Ekle</button></div></div>'
    +'<div class="field"><span class="lbl">Ay</span><div class="chips" id="fMonths">'
    +months.map(function(m){return '<button type="button" class="chip" data-month="'+esc(m)+'" aria-pressed="'+(m===st.month)+'">'+esc(label(m))+'</button>'}).join("")+'</div></div>'
    +(st.multi?'':'<div class="two"><div class="field"><label for="fAmount">Tutar (isteğe bağlı)</label><input type="text" id="fAmount" inputmode="decimal" placeholder="0,00" value="'+esc(st.amountText||"")+'"></div>'
    +'<div class="field"><label for="fNote">Not (isteğe bağlı)</label><input type="text" id="fNote" maxlength="60" placeholder="Örn. ev" value="'+esc(st.note||"")+'"></div></div>');
}
function bindForm(st,redraw){
  function keep(){var a=$("fAmount"),n=$("fNote");if(a)st.amountText=a.value;if(n)st.note=n.value}
  $("fCats").onclick=function(e){var c=e.target.closest("[data-cat]");if(!c)return;keep();st.cat=c.dataset.cat;redraw()};
  $("fMonths").onclick=function(e){var c=e.target.closest("[data-month]");if(!c)return;keep();st.month=c.dataset.month;redraw()};
  $("fNewCat").onclick=function(){$("fNewBox").hidden=false;$("fNewName").focus()};
  $("fNewOk").onclick=function(){var v=$("fNewName").value.trim();if(!v)return;keep();
    if(db.settings.cats.indexOf(v)===-1){db.settings.cats.push(v);load(N.setSettings(JSON.stringify(db.settings)))}
    st.cat=v;redraw()};
  st.read=function(){keep();return {month:st.month,cat:st.cat,amount:parseAmount(st.amountText),note:(st.note||"").trim()}};
}

/* ---------- yeni fatura ---------- */
function openNew(files){
  var k=curKey(),t=todayKey();
  var st={files:files,multi:files.length>1,cat:db.settings.lastCat&&db.settings.cats.indexOf(db.settings.lastCat)!==-1?db.settings.lastCat:db.settings.cats[0],
          month:(k===t||k===shift(t,-1))?k:t,amountText:"",note:"",saved:false};
  function draw(){
    openSheet('<h2>'+(st.multi?files.length+' fatura ekle':'Fatura ekle')+'</h2>'
      +(st.multi?'<div class="strip">'+files.map(function(f){return '<img alt="" src="'+esc(img("tmp",f))+'">'}).join("")+'</div><p class="muted small">Her görsel ayrı bir fatura olarak kaydedilir. Tutarları sonra üzerine dokunup girebilirsin.</p>'
               :'<div class="preview"><img alt="Eklenecek fatura" src="'+esc(img("tmp",files[0]))+'"></div>')
      +formHtml(st)+'<button class="btn primary wide" id="fSave" type="button">Kaydet</button><button class="btn wide" id="fCancel" type="button">Vazgeç</button>',
      function(){if(!st.saved&&!st.redrawing)N.discard()});
    bindForm(st,function(){st.redrawing=true;draw();st.redrawing=false});
    $("fCancel").onclick=closeSheet;
    $("fSave").onclick=function(){
      var v=st.read();st.saved=true;
      load(N.commit(JSON.stringify({files:files,month:v.month,cat:v.cat,amount:v.amount,note:v.note})));
      db.settings.lastCat=v.cat;load(N.setSettings(JSON.stringify(db.settings)));
      var p=v.month.split("-");ym={y:+p[0],m:+p[1]-1};
      closeSheet();render();buzz();toast(st.multi?files.length+" fatura eklendi":"Fatura eklendi");
      if(db.records.length<=files.length)N.askNotify();
    };
  }
  draw();
}
window.onBusy=function(){toast("Görsel alınıyor…",true)};
window.onIncoming=function(err){
  toast(err||"");
  var p=[];try{p=JSON.parse(N.pending())}catch(e){}
  if(p.length)openNew(p);
};

/* ---------- ekle menüsü ---------- */
$("openAdd").onclick=function(){
  openSheet('<h2>Fatura ekle</h2>'
    +'<button class="rowbtn" id="mCam" type="button"><span class="ic"><svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M4 8h3l2-3h6l2 3h3v11H4z"/><circle cx="12" cy="13" r="3.5"/></svg></span><span>Fotoğraf çek<small>Kâğıt fatura ya da fiş için</small></span></button>'
    +'<button class="rowbtn" id="mPick" type="button"><span class="ic"><svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="3" y="4" width="18" height="16" rx="3"/><path d="M3 16l5-5 4 4 3-3 6 6"/><circle cx="15.5" cy="9" r="1.5"/></svg></span><span>Galeriden ya da dosyalardan seç<small>Ekran görüntüsü, fotoğraf ya da PDF</small></span></button>'
    +'<p class="muted small">En hızlısı: başka bir uygulamada Paylaş\'a basıp Fatura kutusu\'nu seçmek.</p>');
  $("mCam").onclick=function(){closeSheet();N.camera()};
  $("mPick").onclick=function(){closeSheet();N.pick()};
};

/* ---------- fatura ayrıntısı ---------- */
function openDetail(r){
  var st={cat:r.cat,month:r.month,amountText:typeof r.amount==="number"?String(r.amount).replace(".",","):"",note:r.note||"",armed:false};
  function draw(){
    openSheet('<h2>'+esc(r.cat)+'</h2><button type="button" class="full" id="dImg" aria-label="Faturayı tam ekran aç"><img alt="" src="'+esc(img("inv",r.file))+'"></button>'+formHtml(st)
      +'<button class="btn primary wide" id="dSave" type="button">Kaydet</button>'
      +'<button class="btn danger wide" id="dDel" type="button">'+(st.armed?"Silmek için tekrar dokun":"Faturayı sil")+'</button>');
    bindForm(st,draw);
    $("dImg").onclick=function(){viewImage(img("inv",r.file))};
    $("dSave").onclick=function(){var v=st.read();
      load(N.update(JSON.stringify({id:r.id,month:v.month,cat:v.cat,amount:v.amount,note:v.note})));closeSheet();render();buzz();toast("Kaydedildi")};
    $("dDel").onclick=function(){if(!st.armed){st.read();st.armed=true;draw();body.scrollTop=body.scrollHeight;return}
      load(N.remove(r.id));closeSheet();render();buzz();toast("Fatura silindi")};
  }
  draw();
}

/* ---------- PDF ---------- */
var exportKey="";
$("openExport").onclick=function(){
  var k=curKey(),recs=monthRecords(k);if(!recs.length)return;
  exportKey=k;
  openSheet('<h2>'+esc(label(k))+' faturaları</h2><p class="muted">'+recs.length+' fatura tek bir PDF dosyası olur: önce özet sayfası, sonra her fatura bir sayfa.</p>'
    +'<div id="xBody"><button class="btn primary wide" id="xGo" type="button">PDF oluştur</button></div>');
  $("xGo").onclick=function(){
    $("xGo").disabled=true;$("xGo").textContent="Hazırlanıyor…";
    var total=0,priced=0;recs.forEach(function(r){if(typeof r.amount==="number"){total+=r.amount;priced++}});
    N.exportPdf(JSON.stringify({
      fileName:"Faturalar "+label(k),title:label(k)+" faturaları",
      subtitle:recs.length+" fatura · "+new Date().toLocaleDateString("tr-TR",{day:"numeric",month:"long",year:"numeric"})+" tarihinde hazırlandı",
      total:priced?money(total):"—",
      rows:recs.map(function(r){return {l:r.cat,r:typeof r.amount==="number"?money(r.amount):"—",s:r.note||""}}),
      pages:recs.map(function(r){return {file:r.file,caption:[r.cat,typeof r.amount==="number"?money(r.amount):"",r.note||""].filter(Boolean).join(" · ")}})
    }));
  };
};
function markSent(){if(!exportKey)return;db.settings.exported[exportKey]=Date.now();load(N.setSettings(JSON.stringify(db.settings)));render()}
window.onExported=function(ok,info){
  var b=$("xBody");if(!b)return;
  if(!ok){b.innerHTML='<p style="color:var(--danger)">PDF oluşturulamadı. '+esc(info||"")+'</p><button class="btn wide" id="xClose" type="button">Kapat</button>';$("xClose").onclick=closeSheet;return}
  b.innerHTML='<div class="done"><span class="tick"><svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"><path d="M5 12.5l4.5 4.5L19 7.5"/></svg></span><strong>PDF hazır</strong><span class="muted small">'+esc(info)+' sayfa</span></div>'
    +'<div style="display:flex;flex-direction:column;gap:10px;margin-top:12px"><button class="btn primary wide" id="xShare" type="button">Paylaş</button><button class="btn wide" id="xSave" type="button">Telefona kaydet</button></div>';
  buzz();
  $("xShare").onclick=function(){N.sharePdf();markSent()};
  $("xSave").onclick=function(){N.savePdf()};
};
window.onSaved=function(ok){toast(ok?"PDF kaydedildi":"PDF kaydedilemedi");if(ok)markSent()};

/* ---------- ayarlar ---------- */
$("openSettings").onclick=function(){
  function draw(){
    openSheet('<h2>Ayarlar</h2><div class="field"><span class="lbl">Fatura türleri</span><div>'
      +db.settings.cats.map(function(c,i){return '<div class="catrow"><span class="cat"><span class="dot" style="background:'+esc(color(c))+'"></span><span>'+esc(c)+'</span></span>'
        +(db.settings.cats.length>1?'<button type="button" class="iconbtn" data-rm="'+i+'" aria-label="'+esc(c)+' türünü kaldır"><svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><path d="M6 6l12 12M18 6L6 18"/></svg></button>':'')+'</div>'}).join("")
      +'</div><div style="display:flex;gap:8px;margin-top:6px"><input type="text" id="sNew" placeholder="Yeni tür" maxlength="24"><button type="button" class="btn" id="sAdd">Ekle</button></div></div>'
      +'<label class="switch"><span><strong>Ay başında hatırlat</strong><br><span class="muted small">Geçen ayın faturaları gönderilmediyse bir bildirim gelir.</span></span><input type="checkbox" id="sRemind"'+(db.settings.remind!==false?" checked":"")+'></label>'
      +'<p class="muted small">Faturaların yalnızca bu telefonda saklanır. Uygulama internete bağlanmaz.</p>'
      +'<button class="btn wide" id="sClose" type="button">Kapat</button>');
    body.querySelectorAll("[data-rm]").forEach(function(b){b.onclick=function(){db.settings.cats.splice(+b.dataset.rm,1);save();draw()}});
    $("sAdd").onclick=function(){var v=$("sNew").value.trim();if(!v||db.settings.cats.indexOf(v)!==-1)return;db.settings.cats.push(v);save();draw()};
    $("sRemind").onchange=function(){db.settings.remind=$("sRemind").checked;save();if(db.settings.remind)N.askNotify()};
    $("sClose").onclick=closeSheet;
  }
  function save(){load(N.setSettings(JSON.stringify(db.settings)));render()}
  draw();
};

/* ---------- açılış ---------- */
load();render();
/* Uygulama bir paylaşımla açıldıysa görsel, sayfa hazır olmadan gelmiş olabilir. */
[300,1200,3000].forEach(function(ms){setTimeout(function(){if(!sheetOpen){var p=[];try{p=JSON.parse(N.pending())}catch(e){}if(p.length){toast("");openNew(p)}}},ms)});

/* ---------- tarayıcı önizlemesi: uygulama dışında örnek verilerle çalışır ---------- */
function mockNative(){
  function paper(title,amount,tint){
    var c=document.createElement("canvas");c.width=480;c.height=640;var x=c.getContext("2d");
    x.fillStyle="#fff";x.fillRect(0,0,480,640);x.fillStyle=tint;x.fillRect(0,0,480,84);
    x.fillStyle="#fff";x.font="700 26px sans-serif";x.fillText(title,28,52);
    x.fillStyle="#c9ccd6";for(var i=0;i<9;i++){x.fillRect(28,130+i*42,i%3===2?250:380,10)}
    x.fillStyle="#14161f";x.font="700 30px sans-serif";x.fillText(amount,28,560);
    x.fillStyle="#9aa0ae";x.font="18px sans-serif";x.fillText("ÖRNEK",370,600);
    return c.toDataURL("image/jpeg",.8)}
  var t=new Date(),k=t.getFullYear()+"-"+String(t.getMonth()+1).padStart(2,"0"),id=0;
  function rec(cat,amount,note,tint){return {id:"d"+(++id),file:paper(cat+" faturası",amount.toLocaleString("tr-TR",{minimumFractionDigits:2})+" TL",tint),month:k,cat:cat,amount:amount,note:note,addedAt:id}}
  var d={records:[rec("Doğalgaz",1284.4,"","#f08a24"),rec("Elektrik",978.35,"","#e5ac00"),rec("Su",415.26,"","#2f9be8"),rec("İnternet",649,"ev","#14a38b")],
         settings:{cats:["Doğalgaz","Elektrik","Su","Telefon","İnternet","Diğer"],exported:{},remind:true}};
  if(/data=worst/.test(location.search)){   // en kötü durum verisi: uzun adlar, çok büyük tutarlar, çok kayıt
    d.settings.cats=["Doğalgaz ve merkezi ısıtma gideri","Elektrik","Su","Diğer"];
    d.records=[];for(var q=0;q<23;q++)d.records.push(rec(d.settings.cats[q%4],q%5===0?12345678.9:q*311.07,q%3===0?"Çok uzun bir not: ofis, depo ve ev aboneliklerinin tamamı":"",["#f08a24","#e5ac00","#2f9be8","#7b8194"][q%4]));
    delete d.records[2].amount;
  }
  var pend=[];
  function out(){return JSON.stringify(d)}
  return {
    data:out,pending:function(){return JSON.stringify(pend)},discard:function(){pend=[]},
    commit:function(j){var i=JSON.parse(j);i.files.forEach(function(f){d.records.push({id:"d"+(++id),file:f,month:i.month,cat:i.cat,amount:i.files.length===1&&i.amount!=null?i.amount:undefined,note:i.note,addedAt:Date.now()+id})});pend=[];return out()},
    update:function(j){var i=JSON.parse(j);d.records.forEach(function(r){if(r.id===i.id){r.month=i.month;r.cat=i.cat;r.note=i.note;if(i.amount!=null)r.amount=i.amount;else delete r.amount}});return out()},
    remove:function(x){d.records=d.records.filter(function(r){return r.id!==x});return out()},
    setSettings:function(j){d.settings=JSON.parse(j);return out()},
    camera:function(){pend=[paper("Yeni fatura","—","#3d4eeb")];setTimeout(function(){window.onIncoming("")},200)},
    pick:function(){pend=[paper("Yeni fatura","—","#3d4eeb")];setTimeout(function(){window.onIncoming("")},200)},
    exportPdf:function(j){var n=JSON.parse(j).pages.length+1;setTimeout(function(){window.onExported(true,n)},700)},
    sharePdf:function(){toast("Önizlemede paylaşım açılmaz")},savePdf:function(){window.onSaved(true)},askNotify:function(){}
  };
}
})();

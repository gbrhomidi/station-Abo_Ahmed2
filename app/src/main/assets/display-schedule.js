(function(){
  'use strict';
  const bridge=window.AndroidInterface||window.androidInterface;
  let enabled=false, from='20:00', to='07:00', desired=null;
  function read(){try{if(!bridge||typeof bridge.getAllSystemSettingsMap!=='function')return;let r=bridge.getAllSystemSettingsMap();r=typeof r==='string'?JSON.parse(r):r;const v=(r&&r.data)||r||{};enabled=String(v.DISPLAY_DARK_MODE_SCHEDULE_ENABLED||'0')==='1';from=String(v.DISPLAY_DARK_MODE_FROM||'20:00');to=String(v.DISPLAY_DARK_MODE_TO||'07:00');apply();}catch(e){console.warn('تعذر قراءة جدولة المظهر',e);}}
  function minute(value){const m=/^(\d{1,2}):(\d{2})$/.exec(value);if(!m)return null;const h=Number(m[1]),n=Number(m[2]);return h<24&&n<60?h*60+n:null;}
  function apply(){if(!enabled){desired=null;return;}const a=minute(from),b=minute(to);if(a===null||b===null)return;const d=new Date(),now=d.getHours()*60+d.getMinutes();desired=a===b?true:(a<b?(now>=a&&now<b):(now>=a||now<b));const root=document.documentElement;root.dataset.theme=desired?'dark':'light';root.style.colorScheme=desired?'dark':'light';document.body&&document.body.classList.toggle('dark-mode',desired);}
  read();setInterval(read,60000);document.addEventListener('visibilitychange',()=>{if(!document.hidden)read();});window.addEventListener('focus',read);new MutationObserver(()=>{if(enabled&&desired!==null&&document.documentElement.dataset.theme!==(desired?'dark':'light'))apply();}).observe(document.documentElement,{attributes:true,attributeFilter:['data-theme']});window.__displaySchedule={refresh:read,isEnabled:()=>enabled};
})();

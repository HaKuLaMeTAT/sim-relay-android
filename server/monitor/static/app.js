const el = id => document.getElementById(id);
const text = (id, value) => { el(id).textContent = value; };
const when = n => n ? new Date(n * 1000).toLocaleString('zh-CN', {month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hour12:false}) : '尚未确认';
let authenticated = false, timer = null, busy = false;
let maintenanceDirty = false;
const pages = ['home','huawei','iphone','settings'];
function navigate(focus = false) {
  const page = pages.includes(location.hash.slice(1)) ? location.hash.slice(1) : 'home';
  for (const name of pages) el('page-' + name).hidden = name !== page;
  el('back').hidden = page === 'home';
  const title = {home:'SIM 中继',huawei:'华为网关',iphone:'iPhone',settings:'计划维护'}[page];
  text('nav-title',title);
  document.title = 'SIM 中继 · ' + (page === 'home' ? '总览' : title);
  if (focus && authenticated) { el(page + '-title').focus({preventScroll:true}); window.scrollTo(0,0); }
}
async function api(path, data) {
  const options = {credentials:'same-origin', cache:'no-store', signal:AbortSignal.timeout(12000)};
  if (data !== undefined) Object.assign(options, {method:'POST',headers:{'Content-Type':'application/json','X-SIM-Relay':'1'},body:JSON.stringify(data)});
  const response = await fetch('/api/' + path, options);
  const result = await response.json();
  if (!response.ok) { const error = new Error(result.error || '请求失败'); error.status = response.status; throw error; }
  return result;
}
function badge(id, label, kind) { text(id,label); el(id).className='badge '+kind; }
function showLogin() { authenticated=false; clearTimeout(timer); el('login').hidden=false; el('dashboard').hidden=true; }
function schedule() { clearTimeout(timer); if (authenticated && !document.hidden) timer=setTimeout(refresh,30000); }
function systemState(kind, title, description) {
  el('system-card').className='hero '+kind;
  text('system-symbol',kind==='good'?'✓':kind==='bad'?'!':'?');
  text('headline',title); text('summary',description);
}
function render(s) {
  el('request-error').hidden=true;
  const maintenance=s.maintenance || {enabled:false,start:'03:00',end:'03:15',active:false};
  const windows=maintenance.windows || [{start:maintenance.start,end:maintenance.end}];
  text('maintenance-summary',maintenance.enabled?(maintenance.active?'维护进行中 · ':'每天 ')+windows.map(w=>w.start+'–'+w.end).join('、')+' · 北京时间':'未启用');
  el('maintenance-notice').hidden=!maintenance.active;
  if (!maintenanceDirty) {
    el('maintenance-enabled').checked=maintenance.enabled;
    renderWindows(windows);
  }
  const checked=s.monitor_fresh, pbx=checked && s.pbx, g=s.gateway, i=s.iphone;
  const h=s.handset_fresh ? s.handset : null;
  const gs=g.probe_state || (g.reachable?'reachable':'unknown');
  const is=i.probe_state || (i.reachable?'reachable':'unknown');
  const gatewayPending=gs==='unknown' || (!g.reachable && !s.gateway_alert_confirmed);
  const gatewayLabel=gs==='unknown'?'探测状态未知':gs==='missing'?'未找到有效注册':s.gateway_alert_confirmed?'SIP 探测持续失败':'探测波动，确认中';
  const ready=pbx && g.reachable && h && h.takeover && h.cellular_ready && h.sip_ready && h.shizuku==='CONNECTED';
  if (!checked) systemState('warn','暂时无法确认','服务器检查结果已过期，请刷新后重试。');
  else if (!pbx) systemState('bad','系统需要检查','电话服务器连接异常。');
  else if (!g.reachable) systemState(gatewayPending?'warn':'bad',gatewayPending?'连接状态确认中':'系统需要检查','华为：'+gatewayLabel+'。请查看网关详情。');
  else if (!i.reachable) systemState(is==='unknown'?'warn':'bad',is==='unknown'?'连接状态确认中':'系统需要检查',is==='unknown'?'iPhone 探测状态未知。':'iPhone 客户端与推送代注册均不可达。');
  else if (!h) systemState('warn','手机状态待确认','接入链路可达，但华为详细状态缺失或已过期。');
  else if (!ready || !h.sms_enabled) systemState('bad','系统需要检查',!ready?'华为电话网关尚未就绪。':'华为短信接收未开启。');
  else if (h.pending_sms || s.notification_queue) systemState('warn','有消息等待提交','接入链路正常，请查看短信与通知队列。');
  else systemState('good','系统运行正常','已监测的电话、短信接入与服务器状态正常。');
  const gatewayKind=!pbx?'warn':!g.reachable?(gatewayPending?'warn':'bad'):!h?'warn':ready&&h.sms_enabled?'good':'bad';
  badge('gateway-badge',!pbx?'未知':!g.reachable?(gatewayPending?'确认中':'链路异常'):!h?'待确认':ready&&h.sms_enabled?'已就绪':'需检查',gatewayKind);
  text('gateway-preview',!pbx?'暂时无法判断':!g.reachable?gatewayLabel:!h?'手机状态待确认':!ready?'电话网关未就绪':!h.sms_enabled?'短信接收未开启':'电话与短信已就绪');
  el('gateway-dot').className='status-dot '+gatewayKind;
  text('gateway-state',ready?'电话网关已就绪':!pbx?'暂时无法判断':!g.reachable?gatewayLabel:!h?'等待手机状态上报':'手机准备状态异常');
  text('gateway-note',pbx&&!g.reachable ? (gs==='unreachable'?'注册记录仍在，探测失败持续 5 分钟后才提醒；这不代表手机程序停止。':gs==='missing'?'服务器未找到有效注册，持续 90 秒后提醒。':'探测尚无确定结果，不计作掉线，也不视为正常。') : h ? (h.shizuku!=='CONNECTED'?'Shizuku 未连接，请在华为上启动并打开 SIM 中继。':!h.takeover?'网关接管已暂停。':'SIP 为服务器最近检查结果，手机详细状态以最近上报为准。') : '手机上报缺失或超过 45 分钟，无法确认 Shizuku、SIM 和电量。');
  text('gateway-link',!pbx?'未知':g.reachable?'可达'+(g.rtt_ms==null?'':' · '+g.rtt_ms+' ms'):gs==='missing'?'无有效注册':gs==='unreachable'?'注册仍在 · 探测未通过':'注册仍在 · 探测未知');
  text('shizuku',h?(h.shizuku==='CONNECTED'?'已连接':'未就绪'):'未知');
  text('takeover',h?(h.takeover?'已开启':'已暂停'):'未知');
  text('sim',h?(h.sim_count+' 张 · '+(h.cellular_ready?'已准备':!h.sip_ready?'等待 SIP 就绪':'通话准备待检查')):'未知');
  text('sms-enabled',h?(h.sms_enabled?'已开启':'未开启'):'未知');
  text('sms',h?h.pending_sms+' 条':'未知');
  text('battery',h?h.battery+'%'+(h.charging?' · 充电中':''):'未知');
  text('boot',h?when(s.handset.received_at-h.uptime_seconds):'未知');
  text('handset-time',s.handset?when(s.handset.received_at)+(h?'':' · 已过期'):'尚无上报');
  const iphoneKind=!pbx||is==='unknown'?'warn':i.reachable?'good':'bad';
  badge('iphone-badge',!pbx||is==='unknown'?'未知':i.reachable?'接入可达':'接入异常',iphoneKind);
  el('iphone-dot').className='status-dot '+iphoneKind;
  const iphoneState=!pbx||is==='unknown'?'暂时无法判断':i.push?'推送代注册在线':i.direct?'客户端注册可达':'未找到可达注册';
  text('iphone-state',iphoneState); text('iphone-preview',iphoneState);
  text('iphone-note',pbx&&is==='unknown'?'注册记录存在，但尚无确定探测结果；不会直接判定掉线。':!pbx?'电话服务器不可用，无法核实注册状态。':i.push?'后台代注册正常；实际联网与通知权限需要在 iPhone 上确认。':i.direct?'检测到客户端注册；后台推送仍需独立测试。':'检查 Acrobits 账号或网络连接。');
  text('direct',!pbx?'未知':i.direct?'可达':'未检测到');
  text('push',!pbx?'未知':i.push?'可达':'未检测到');
  text('confirmed',when(s.last_confirmed));
  text('pbx',!checked?'未知':s.pbx?'运行正常':'无法连接');
  text('monitor',checked?'检查正常':'检查已过期');
  text('queue',s.notification_queue+' 条');
  text('updated','最近检查 '+when(s.checked_at));
  const list=el('events'); list.replaceChildren();
  const names={gateway:'华为 SIP 链路',handset:'华为网关状态',telemetry:'华为状态上报',iphone:'iPhone SIP / 推送注册',pbx:'电话服务器'};
  for (const event of s.events) { const li=document.createElement('li'); li.textContent=(event.healthy?'恢复 · ':'异常 · ')+(names[event.name]||event.name); const small=document.createElement('small'); small.textContent=when(event.at)+(event.reason?' · '+event.reason:''); li.append(small); list.append(li); }
  if (!s.events.length) { const li=document.createElement('li'); li.className='empty'; li.textContent='暂无变化，系统持续监测中。'; list.append(li); }
}
async function refresh() {
  if (busy) return;
  busy=true; el('refresh').disabled=true;
  try { const status=await api('status'); authenticated=true; el('login').hidden=true; el('dashboard').hidden=false; render(status); navigate(); }
  catch (error) {
    if (error.status===401) showLogin();
    else if (authenticated) {
      el('request-error').hidden=false; text('request-error','无法获取最新状态。下方为上次结果，不代表当前在线。');
      systemState('warn','暂时无法确认','状态服务暂不可达，请稍后刷新。');
      badge('gateway-badge','数据未更新','warn'); badge('iphone-badge','数据未更新','warn');
      for (const name of ['gateway','iphone']) { text(name+'-preview','数据未更新'); el(name+'-dot').className='status-dot warn'; }
    } else { showLogin(); text('login-error','状态服务暂不可达，请稍后重试。'); }
  } finally { busy=false; el('refresh').disabled=false; schedule(); }
}
el('login-form').addEventListener('submit',async event=>{event.preventDefault(); const button=event.submitter; button.disabled=true; text('login-error',''); try{await api('login',{password:el('password').value}); el('password').value=''; await refresh();}catch(error){text('login-error',error.message);}finally{button.disabled=false;}});
el('refresh').addEventListener('click',refresh);
el('logout').addEventListener('click',async()=>{try{await api('logout',{});showLogin();}catch(error){el('request-error').hidden=false;text('request-error',error.message);}});
el('test').addEventListener('click',async()=>{el('test').disabled=true;try{await api('test',{});text('test-result','测试已排队。请查看 Acrobits 通知中的六位确认码；提交成功不代表已送达。');}catch(error){text('test-result',error.message);}finally{el('test').disabled=false;}});
el('confirm-form').addEventListener('submit',async event=>{event.preventDefault();const button=event.submitter;button.disabled=true;try{await api('confirm',{code:el('code').value});el('code').value='';text('test-result','已记录这次实机收件确认。');await refresh();}catch(error){text('test-result',error.message);}finally{button.disabled=false;}});
window.addEventListener('hashchange',()=>navigate(true));
el('maintenance-form').addEventListener('input',()=>{maintenanceDirty=true;text('maintenance-result','尚未保存');});
el('maintenance-form').addEventListener('submit',async event=>{
  event.preventDefault();const button=event.submitter;button.disabled=true;
  try {
    await api('maintenance',{enabled:el('maintenance-enabled').checked,windows:readWindows()});
    maintenanceDirty=false;text('maintenance-result','已保存。下一次状态检查起生效。');await refresh();
  } catch(error) {text('maintenance-result',error.message);}
  finally {button.disabled=false;}
});
document.addEventListener('visibilitychange',()=>{clearTimeout(timer);if(!document.hidden)refresh();});
navigate(); refresh();

function readWindows() {
  return Array.from(el('maintenance-windows').children).map(row=>({start:row.querySelector('[data-start]').value,end:row.querySelector('[data-end]').value}));
}
function renderWindows(windows) {
  el('maintenance-windows').replaceChildren();
  windows.forEach((w,index)=>{
    const row=document.createElement('div');row.className='group rows maintenance-fields';
    for (const key of ['start','end']) {
      const label=document.createElement('label');label.className='setting-row';
      const span=document.createElement('span');span.textContent='时段 '+(index+1)+' · '+(key==='start'?'开始':'结束');
      const input=document.createElement('input');input.type='time';input.required=true;input.value=w[key];input.dataset[key]='';
      if(index===0) input.id='maintenance-'+key;
      label.append(span,input);row.append(label);
    }
    const remove=document.createElement('button');remove.type='button';remove.textContent='删除时段 '+(index+1);remove.disabled=windows.length===1;
    remove.addEventListener('click',()=>{const current=readWindows();current.splice(index,1);renderWindows(current);maintenanceDirty=true;text('maintenance-result','尚未保存');});
    row.append(remove);el('maintenance-windows').append(row);
  });
  el('maintenance-add').disabled=windows.length>=8;
}
el('maintenance-add').addEventListener('click',()=>{const windows=readWindows();if(windows.length>=8)return;windows.push({start:'15:00',end:'15:30'});renderWindows(windows);maintenanceDirty=true;text('maintenance-result','尚未保存');});

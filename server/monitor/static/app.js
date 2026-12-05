const el = id => document.getElementById(id);
const text = (id, value) => { el(id).textContent = value; };
const when = n => n ? new Date(n * 1000).toLocaleString('zh-CN', {month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hour12:false}) : '尚未确认';
let authenticated = false, timer = null, busy = false;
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
function render(s) {
  el('request-error').hidden=true;
  const checked=s.monitor_fresh, pbx=checked && s.pbx, g=s.gateway, i=s.iphone;
  const h=s.handset_fresh ? s.handset : null;
  const ready=pbx && g.reachable && h && h.takeover && h.cellular_ready && h.sip_ready && h.shizuku==='CONNECTED';
  text('headline', !checked ? '状态检查已过期' : !pbx ? '电话服务需要检查' : !g.reachable ? '华为连接需要检查' : !i.reachable ? 'iPhone 接入需要检查' : !h ? '连接在线，手机状态待核对' : !ready ? '华为网关需要检查' : '两端连接可达');
  text('summary', '注册和推送代注册反映接入链路；iPhone 实际收件情况请通过测试通知确认。');
  badge('gateway-badge',!pbx?'未知':!g.reachable?'连接异常':!h?'待核对':ready?'已就绪':'需检查',!pbx||!h?'warn':ready?'good':'bad');
  text('gateway-state',ready?'电话网关已就绪':!pbx?'暂时无法判断':!g.reachable?'SIP 链路不可达':!h?'等待手机状态上报':'手机准备状态异常');
  text('gateway-note',h ? (h.shizuku!=='CONNECTED'?'Shizuku 未连接，请在华为上启动并打开 SIM 中继。':!h.takeover?'网关接管已暂停。':'状态来自服务器探测与手机独立上报。') : '手机上报缺失或已超过 5 分钟，不能确认当前 Shizuku、SIM 和电量。');
  text('gateway-link',!pbx?'未知':g.reachable?'已注册 · '+(g.rtt_ms==null?'可达':g.rtt_ms+' ms'):'未注册 / 不可达');
  text('shizuku',h?(h.shizuku==='CONNECTED'?'已连接':'未就绪'):'未知');
  text('sim',h?(h.sim_count+' 张 · '+(h.cellular_ready?'已准备':'待检查')):'未知');
  text('sms',h?(h.pending_sms+' 条'+(h.sms_enabled?'':' · 接收未开启')):'未知');
  text('battery',h?h.battery+'%'+(h.charging?' · 充电中':''):'未知');
  text('boot',h?when(s.handset.received_at-h.uptime_seconds):'未知');
  text('handset-time',s.handset?'手机上报 '+when(s.handset.received_at)+(h?'':' · 已过期'):'尚无手机上报');
  badge('iphone-badge',!pbx?'未知':i.reachable?'接入可达':'接入异常',!pbx?'warn':i.reachable?'good':'bad');
  text('iphone-state',!pbx?'暂时无法判断':i.push?'推送代注册在线':i.direct?'客户端注册可达':'未找到可达注册');
  text('iphone-note',!pbx?'电话服务器不可用，无法核实注册状态。':i.push?'后台代注册正常；这不能证明 iPhone 当前联网或允许通知。':i.direct?'检测到客户端注册；后台推送仍需独立测试。':'客户端和推送代注册均不可达，检查 Acrobits 账号或网络。');
  text('direct',!pbx?'未知':i.direct?'可达':'未检测到（休眠时可正常）');
  text('push',!pbx?'未知':i.push?'可达':'未检测到');
  text('confirmed',when(s.last_confirmed));
  text('pbx',!checked?'未知':s.pbx?'运行正常':'无法连接');
  text('monitor',checked?'检查正常':'检查已过期');
  text('queue',s.notification_queue+' 条');
  text('updated','检查于 '+when(s.checked_at));
  const list=el('events'); list.replaceChildren();
  const names={gateway:'华为 SIP 链路',handset:'华为网关状态',iphone:'iPhone SIP / 推送注册',pbx:'电话服务器'};
  for (const event of s.events) { const li=document.createElement('li'); li.textContent=(event.healthy?'恢复 · ':'异常 · ')+(names[event.name]||event.name); const small=document.createElement('small'); small.textContent=when(event.at); li.append(small); list.append(li); }
  if (!s.events.length) { const li=document.createElement('li'); li.className='empty'; li.textContent='尚无状态变化；监测已开始。'; list.append(li); }
}
async function refresh() {
  if (busy) return;
  busy=true; el('refresh').disabled=true;
  try { const status=await api('status'); authenticated=true; el('login').hidden=true; el('dashboard').hidden=false; render(status); }
  catch (error) {
    if (error.status===401) showLogin();
    else if (authenticated) {
      el('request-error').hidden=false; text('request-error','无法获取最新状态。下方为上次结果，请勿将其视为当前在线。'); text('headline','无法确认当前连接');
      badge('gateway-badge','数据未更新','warn'); badge('iphone-badge','数据未更新','warn');
    } else { showLogin(); text('login-error','状态服务暂不可达，请稍后重试。'); }
  } finally { busy=false; el('refresh').disabled=false; schedule(); }
}
el('login-form').addEventListener('submit',async event=>{event.preventDefault(); const button=event.submitter; button.disabled=true; text('login-error',''); try{await api('login',{password:el('password').value}); el('password').value=''; await refresh();}catch(error){text('login-error',error.message);}finally{button.disabled=false;}});
el('refresh').addEventListener('click',refresh);
el('logout').addEventListener('click',async()=>{try{await api('logout',{});showLogin();}catch(error){text('test-result',error.message);}});
el('test').addEventListener('click',async()=>{el('test').disabled=true;try{await api('test',{});text('test-result','测试已排队。请查看 Acrobits 通知中的六位确认码；提交成功不代表已送达。');}catch(error){text('test-result',error.message);}finally{el('test').disabled=false;}});
el('confirm-form').addEventListener('submit',async event=>{event.preventDefault();const button=event.submitter;button.disabled=true;try{await api('confirm',{code:el('code').value});el('code').value='';text('test-result','已记录这次实机收件确认。');await refresh();}catch(error){text('test-result',error.message);}finally{button.disabled=false;}});
document.addEventListener('visibilitychange',()=>{clearTimeout(timer);if(!document.hidden)refresh();});
refresh();

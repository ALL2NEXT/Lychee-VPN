import { ADMIN_API_BASE, adminJsonRequest } from "../../core/network/admin-api.client.js";

const pages = ['activity','incidents','rules'];
const offsets = new Map();
const revisions = new Map();
const labels = {uid:'账户',device:'设备',ip:'IP',action:'行为',result:'结果',status:'HTTP',
  request_id:'请求 ID',kind:'异常类型',risk:'风险',state:'审核状态',from:'开始时间',to:'结束时间',
  occurred_at:'北京时间',last_seen_at:'最近发生',hits:'次数',path:'接口',strategy:'处理',name:'规则',
  enabled:'启用',threshold:'阈值',window_ms:'窗口（毫秒）',dimension:'检测维度'};
const choicesByField = {
  result: {success:'成功',failure:'失败',fault:'系统故障'},
  risk: {low:'低',medium:'中',high:'高'},
  state: {pending:'待审核',reviewed:'已审核',dismissed:'已忽略',ban:'已封禁设备'},
  strategy: {record:'记录',reject:'拒绝',limit:'限流'},
};
const fields = {
  activity:['uid','device','ip','action','result','request_id','from','to'],
  incidents:['uid','device','ip','kind','risk','state','request_id','from','to'],
  rules:[],
};
const columns = {
  activity:['occurred_at','action','result','status','uid','device','ip','path'],
  incidents:['last_seen_at','kind','risk','hits','state','uid','device','ip','strategy'],
  rules:['name','dimension','path','enabled','risk','threshold','window_ms','strategy'],
};
function panel(key) { return document.querySelector('[data-panel="'+key+'"]'); }
function button(parent,label,fn) {
  const b = document.createElement('button');
  b.type = 'button';
  b.textContent = label;
  b.onclick = fn;
  parent.append(b);
  return b;
}
function display(value,key) {
  if (key.endsWith('_at')) return new Date(value).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai'});
  return choicesByField[key]?.[value] ?? value ?? '—';
}
function ruleCell(td,row,key) {
  const choices = key === 'dimension' ? ['ip','ip_path'] : key === 'risk' ? ['low','medium','high'] : key === 'strategy'
    ? (['register','frequency','login_failure','brute_force'].includes(row.id) ? ['record','limit','reject'] : ['record']) : null;
  const input = document.createElement(choices ? 'select' : 'input');
  if (choices) choices.forEach(v => input.add(new Option(({ip:'IP',ip_path:'IP 和接口',low:'低',medium:'中',high:'高',record:'记录',limit:'限流',reject:'拒绝'})[v],v)));
  else input.type = key === 'enabled' ? 'checkbox' : key === 'path' ? 'text' : 'number';
  input.setAttribute('aria-label',row.name+labels[key]);
  if (key === 'path') input.placeholder = '全部接口';
  input.value = row[key];
  input.checked = !!row[key];
  input.onchange = () => { row[key] = choices || key === 'path' ? input.value : key === 'enabled' ? input.checked : Number(input.value); };
  td.append(input);
}

export async function loadActivity(key) {
  const root = panel(key);
  const revision = (revisions.get(key) || 0)+1;
  revisions.set(key,revision);
  const status = root.querySelector('[role=status]');
  const query = new URLSearchParams(new FormData(root.querySelector('form')));
  for (const date of ['from','to']) if (query.get(date)) query.set(date,Date.parse(query.get(date)+':00+08:00')+(date === 'to' ? 59999 : 0));
  const offset = offsets.get(key) || 0;
  query.set('offset',offset);
  status.textContent = '正在读取…';
  try {
    const data = await adminJsonRequest(ADMIN_API_BASE+'/'+key+'?'+query);
    if (revision !== revisions.get(key)) return false;
    const table = root.querySelector('table');
    table.replaceChildren();
    const head = table.createTHead().insertRow();
    for (const col of columns[key].concat('操作')) {
      const th = document.createElement('th');
      th.textContent = labels[col] || col;
      head.append(th);
    }
    const body = table.createTBody();
    for (const item of data.results) {
      const tr = body.insertRow();
      if (key === 'rules') { item.enabled = !!item.enabled; item.path = JSON.parse(item.parameters).path || ''; }
      for (const col of columns[key]) {
        const cell = tr.insertCell();
        if (key === 'rules' && col !== 'name') ruleCell(cell,item,col);
        else cell.textContent = display(item[col],col);
      }
      const actions = tr.insertCell();
      async function save(state) {
        try {
          await adminJsonRequest(ADMIN_API_BASE+'/'+key,{method:'PUT',body:JSON.stringify(key === 'rules' ? item : {id:item.id,state})});
          await loadActivity(key);
        } catch (e) { status.textContent = e.message; }
      }
      if (key === 'rules') button(actions,'保存',() => save());
      else {
        const details = document.createElement('details');
        const title = document.createElement('summary');
        title.textContent = '详情';
        details.append(title);
        for (const [k,v] of Object.entries(item)) {
          if (k === 'bucket') continue;
          const line = document.createElement('p');
          line.textContent = (labels[k] || k)+'  '+display(v,k);
          details.append(line);
        }
        actions.append(details);
        if (key === 'incidents') {
          button(actions,'已审核',() => save('reviewed'));
          button(actions,'忽略',() => save('dismissed'));
          if (item.device) button(actions,'封禁设备',() => {
            if (confirm('封禁此设备并撤销会话？ '+item.device)) void save('ban');
          });
        }
      }
    }
    status.textContent = key === 'rules' ? '频率规则超过阈值后触发。登录失败策略在当前窗口内对后续登录生效。' :
      data.results.length ? '第 '+(1+offset/50)+' 页 · '+data.results.length+' 条' : '没有匹配的记录';
    const nav = root.querySelector('[data-pages]');
    nav.replaceChildren();
    if (key !== 'rules') for (const step of [-50,50]) {
      button(nav,step<0?'上一页':'下一页',() => { offsets.set(key,offset+step); void loadActivity(key); }).disabled =
        step<0 ? !offset : !data.more;
    }
    return true;
  } catch (e) {
    if (revisions.get(key) === revision) status.textContent = e.message;
    return false;
  }
}
export function initializeActivity() {
  for (const key of pages) {
    const form = panel(key).querySelector('form');
    if (key === 'rules') continue;
    for (const name of fields[key]) {
      const options = choicesByField[name];
      const input = document.createElement(options ? 'select' : 'input');
      if (options) {
        input.add(new Option('全部'+labels[name],''));
        Object.entries(options).forEach(([value,title]) => input.add(new Option(title,value)));
      }
      input.name = name;
      input.placeholder = labels[name];
      input.setAttribute('aria-label',labels[name]);
      if (['from','to'].includes(name)) {
        input.type = 'datetime-local';
        form.append(labels[name]+'（北京）');
      }
      form.append(input);
    }
    button(form,'查询',null).type = 'submit';
    form.onsubmit = e => { e.preventDefault(); offsets.set(key,0); void loadActivity(key); };
  }
}
export function resetActivity() {
  offsets.clear();
  for (const key of pages) {
    revisions.set(key,(revisions.get(key)||0)+1);
    panel(key).querySelector('table').replaceChildren();
    panel(key).querySelector('form').reset();
    panel(key).querySelector('[data-pages]').replaceChildren();
    panel(key).querySelector('[role=status]').textContent = '';
  }
}

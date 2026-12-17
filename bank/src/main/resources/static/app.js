'use strict';
const html = htm.bind(React.createElement);
const {useState, useEffect} = React;
const paths = {
  menu:'M3 5h18M3 12h18M3 19h18',
  card:'M2 5h20v14H2zM2 10h20M6 15h4',
  deposits:'M2 9 12 3l10 6H2ZM5 12v6m5-6v6m4-6v6m5-6v6M2 21h20',
  calculator:'M5 2h14v20H5z M8 6h8M9 10h.1M15 10h.1M9 14h.1M15 14h.1M9 18h.1M15 18h.1',
  mail:'M3 5h18v14H3z M3 6l9 7 9-7',
  lock:'M5 10h14v11H5z M8 10V7a4 4 0 0 1 8 0v3 M12 14v3',
  eye:'M2 12Q12 -3 22 12Q12 27 2 12Z M15 12a3 3 0 1 1-6 0 3 3 0 1 1 6 0',
  arrow:'M4 12h16m-6-6 6 6-6 6',
  send:'M5 19 19 5M6 5h13v13',
  receive:'M19 5 5 19m13 0H5V6',
  home:'M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z',
  activity:'M3 7h18m-5-5 5 5-5 5M21 17H3l5 5M3 17l5-5',
  shield:'M12 2l8 3v6q0 7-8 11-8-4-8-11V5z M8 11l3 3 5-5',
  logout:'M9 4H4v16h5M8 12h13l-4-4M21 12l-4 4',
  star:'M11 3Q10 12 2 13q8 1 9 9 1-8 9-9-8-1-9-10ZM19 2v6m-3-3h6',
  close:'M6 6l12 12M18 6 6 18', user:'M16 7a4 4 0 1 1-8 0 4 4 0 0 1 8 0M4 21a8 7 0 0 1 16 0',
  key:'M13 11a6 6 0 1 0-2-2l-9 9v4h4v-3h3z'
};
function icon(name) {
  return html`<svg aria-hidden="true" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round"><path d=${paths[name]}/></svg>`;
}
const brand=html`<div className="brand"><svg width="42" height="37" viewBox="0 0 42 37" fill="currentColor"><path d="M0 34 19 2h6l-6 11L7 34zm12 0 15-26 15 26h-8l-7-13-8 13Z"/></svg>Crest Bank</div>`;
const rupees = new Intl.NumberFormat('en-IN',{style:'currency',currency:'INR'});
const money = paise => rupees.format(paise/100);
let config;
const tabsChannel=typeof BroadcastChannel==='function'?new BroadcastChannel('crest-sessions'):null;
let deadline=0,ending=false;
function activity(at=Date.now(),share=true){
  if(ending||!config?.signedIn||config.idleSeconds<=0)return;
  deadline=Math.max(deadline,at+config.idleSeconds*1000);
  if(share)tabsChannel?.postMessage({tag:config.loginTag,at});
  window.dispatchEvent(new Event('crest-activity'));
}
function clearSession(){
  ending=true;
  root.unmount();
  location.replace('/');
}
async function signOut(){
  if(ending)return;
  ending=true;
  root.unmount();
  try {
    const logout=token=>fetch('/logout',{method:'POST',headers:{'X-CSRF-TOKEN':token,Accept:'application/json'},signal:AbortSignal.timeout(5000)});
    const result=await logout(config.token);
    if(result.status===403){
      const res=await fetch('/api/csrf',{signal:AbortSignal.timeout(5000)});
      if(!res.ok)throw Error('Session unavailable.');
      const current=await res.json();
      if(current.signedIn||current.pending){
        if(current.loginTag!==config.loginTag||(await logout(current.token)).status!==204)
          throw Error('Session changed.');
      }
    }else if(result.status!==204)throw Error('Sign-out not confirmed.');
    tabsChannel?.postMessage({tag:config.loginTag,ended:true});
    location.replace('/');
  } catch {
    const app=document.querySelector('#app');
    app.textContent='Account hidden. Sign-out was not confirmed. ';
    const retry=document.createElement('button');
    retry.textContent='Retry sign-out';
    retry.onclick=signOut;
    app.append(retry);
    ending=false;
    window.addEventListener('online',signOut,{once:true});
  }
}
if(tabsChannel)tabsChannel.onmessage=({data})=>{
  if(ending||!config?.signedIn)return;
  if(data.tag!==config.loginTag){if(data.login)clearSession();return;}
  if(data.ended)clearSession();
  else if(Number.isFinite(data.at))activity(Math.min(Date.now(),data.at),false);
};
async function api(path, data, json=false) {
  const started=Date.now();
  const options=data ? {method:'POST',headers:{'X-CSRF-TOKEN':config.token,Accept:path==='/login'?'application/json':'*/*',
    'Content-Type':json?'application/json':'application/x-www-form-urlencoded'},
    body:json?JSON.stringify(data):new URLSearchParams(data)} : {};
  const res=await fetch(path,options);
  const body=res.ok&&res.headers.get('Content-Type')?.startsWith('application/pdf')?
    await res.blob():await res.json().catch(()=>({}));
  if(!res.ok) {
    if(res.status===401 && path!=='/login') clearSession();
    if(res.status===403 && config?.signedIn && !body.message)clearSession();
    if(res.status===403 && !body.message) throw Error('Session expired. Refresh this page.');
    throw Error(body.message || (path==='/login'?'Check your email and password, or try again in 15 minutes.':'Request unsuccessful. Please try again.'));
  }
  if(path!=='/api/csrf'&&path!=='/api/reset')activity(started);
  return body;
}
function SessionGuard(){
  const [seconds,setSeconds]=useState(null),[busy,wait]=useState(false),[error,fail]=useState('');
  const dialog=React.useRef(null);
  useEffect(()=>{
    let timer;
    function check(){
      clearTimeout(timer);
      if(!deadline||ending)return;
      const left=deadline-Date.now();
      if(left<=0){signOut();return;}
      setSeconds(left<=60000?Math.ceil(left/1000):null);
      timer=setTimeout(check,left>60000?left-60000:Math.min(1000,left));
    }
    check();
    window.addEventListener('crest-activity',check);
    document.addEventListener('visibilitychange',check);
    window.addEventListener('pageshow',check);
    return ()=>{
      clearTimeout(timer);
      window.removeEventListener('crest-activity',check);
      document.removeEventListener('visibilitychange',check);
      window.removeEventListener('pageshow',check);
    };
  },[]);
  useEffect(()=>{
    if(seconds!==null&&!dialog.current.open)dialog.current.showModal();
    if(seconds===null){dialog.current.close();fail('');}
  },[seconds]);
  async function extend(){
    wait(true);fail('');
    try{await api('/api/sessions/extend',{});}
    catch(e){fail(e.message);}
    finally{wait(false);}
  }
  return html`<dialog className="expiry" ref=${dialog} aria-labelledby="expiryTitle" onCancel=${e=>e.preventDefault()}>
    <h3 id="expiryTitle">${icon('lock')} Still there?</h3>
    <p>For your security, you’ll be signed out in <b role="timer">${seconds} seconds</b>.</p>
    ${error&&html`<p className="error" role="alert">${error}</p>`}
    <div className="between"><button className="link" onClick=${signOut}>Sign out</button>
      <button disabled=${busy} onClick=${extend}>Stay signed in</button></div>
  </dialog>`;
}
function Field({label,name,type='text',symbol,autoComplete,...props}) {
  const [visible,show]=useState(false);
  return html`<label>${label}<span className="field">${symbol&&icon(symbol)}
    <input name=${name} required type=${visible?'text':type} autoComplete=${autoComplete||'off'} ...${props}/>
    ${type==='password'&&html`<button type="button" className="bare" aria-label=${visible?'Hide':'Show'} aria-pressed=${visible} onClick=${()=>show(!visible)}>${icon('eye')}</button>`}
  </span></label>`;
}
const pinField=html`<${Field} label="Transfer PIN" name="pin" type="password" symbol="lock" placeholder="6 digits" inputMode="numeric" pattern="[0-9]{6}" maxLength="6"/>`;
function googleError(){
  const params=new URLSearchParams(location.search);
  if(!params.has('error'))return '';
  const messages=new Map([
    ['session','Google sign-in lost its session. Allow cookies and try again from one Crest tab in the same browser.'],
    ['client','Google rejected the OAuth client. Restart Crest Providers with the matching Web client ID and full client secret.'],
    ['expired','Google’s sign-in code expired or was already used. Start a new sign-in here.'],
    ['denied','Google access was cancelled or denied. Check that this account is an allowed test user.'],
    ['redirect','The Google redirect URI does not match. Check the Web client settings shown in the launcher.'],
    ['connection','Crest could not reach Google securely. Check your connection and computer clock, then retry.'],
    ['identity','Crest could not validate the Google ID token. Check the computer clock and Google client configuration.'],
    ['profile','Google did not return the required profile. Allow access to your email and retry.'],
    ['exchange','Google did not complete the code exchange. Check that the client secret belongs to this Web client.'],
    ['account','This email cannot be linked to that Google account. If you registered with a password, sign in with your password.'],
    ['email','Choose a Google account with a verified email address.']
  ]);
  return messages.get(params.get('error'))||'Google sign-in did not finish. Start a new sign-in from this page.';
}
function Auth({initial='LOGIN',address=''}) {
  const [mode,setMode]=useState(initial),[email,setEmail]=useState(address),[sent,setSent]=useState(false);
  const [busy,setBusy]=useState(false),[error,setError]=useState(googleError);
  const login=mode==='LOGIN',register=mode==='REGISTER';
  const [expiry,setExpiry]=useState(0),[now,tick]=useState(Date.now),[retryAt,setRetry]=useState(0);
  const seconds=Math.max(0,Math.ceil((expiry-now)/1000));
  const retry=Math.max(0,Math.ceil((retryAt-now)/1000));
  useEffect(()=>{
    if(!sent)return;
    const timer=setInterval(()=>tick(Date.now()),1000);
    return ()=>clearInterval(timer);
  },[sent]);
  function change(m) { setMode(m); setSent(false); setError(''); }
  async function sendCode() {
    const {validForMs}=await api('/api/code',{email,purpose:mode});
    const time=Date.now();
    tick(time);setExpiry(time+validForMs);setRetry(time+30000);setSent(true);
  }
  async function resend() {
    setBusy(true);setError('');
    try { await sendCode(); }
    catch(e){setError(e.message);}
    finally{setBusy(false);}
  }
  async function submit(event,demo=null) {
    event.preventDefault();
    const values=demo||Object.fromEntries(new FormData(event.currentTarget));
    setBusy(true); setError('');
    try {
      if(login) { await openSession(await api('/login',values)); }
      else if(!sent)await sendCode();
      else {
        await api('/api/reset',{...values,email,purpose:mode});
        location.replace('/?updated');
      }
    } catch(e) { setError(e.message); }
    finally { setBusy(false); }
  }
  return html`<main className="auth">
    <section className="art">${brand}<h1>Banking with<br/>a clearer view.</h1>
      <p>One place for your everyday finances.</p></section>
    <section className="entry"><div>${brand}
      <h2>${login?'Welcome back':register?'Open an account':mode==='PIN'?'Set or reset PIN':'Reset password'}</h2>
      <p>${login?'Sign in to your Crest Bank account.':sent?config.mailbox?'Find your code in .local/mailbox.txt.':'Enter the code we emailed you. It expires in 10 minutes.':'Verify your email to continue.'}</p>
      ${login&&location.search.includes('updated')&&html`<p className="notice">Details saved. Please sign in.</p>`}
      <form key=${mode+sent} onSubmit=${submit}>
        <${Field} label="Email address" symbol="mail" name=${login?'username':'email'} type="email" placeholder="you@example.com" autoComplete="username" value=${email} onChange=${e=>setEmail(e.target.value)} readOnly=${sent||busy}/>
        ${sent&&html`<${Field} key=${expiry} label="Verification code" name="code" symbol="key" autoComplete="one-time-code" placeholder="Paste the latest code"/>
          <div className="between codeActions">
            <small role="timer">${seconds?'Expires in '+Math.floor(seconds/60)+':'+String(seconds%60).padStart(2,'0'):'Code expired'}</small>
            <button className="link" type="button" disabled=${busy||retry>0} onClick=${resend}>${retry?'Resend in '+retry+'s':'Resend code'}</button>
          </div>`}
        ${sent&&register&&html`<${Field} label="Full name" name="name" symbol="user" maxLength="64"/>`}
        ${(login||sent&&mode!=='PIN')&&html`<${Field} label=${login?'Password':'New password'} symbol="lock" type="password" name="password" autoComplete=${login?'current-password':'new-password'} placeholder=${login?'Enter your password':'At least 12 characters'}/>`}
        ${sent&&mode!=='PASSWORD'&&pinField}
        ${login&&html`<div className="between"><button className="link" type="button" onClick=${()=>change('PIN')}>Forgot PIN?</button><button className="link" type="button" onClick=${()=>change('PASSWORD')}>Forgot password?</button></div>`}
        ${error&&html`<div className="error" role="alert">${error}</div>`}
        <button disabled=${busy||(sent&&!seconds)}>${busy?'Please wait…':login?'Sign in':!sent?'Send verification code':register?'Create account':'Save changes'} ${icon('arrow')}</button>
      </form>
      ${login&&config.google&&html`<a className="button outline" href="/oauth2/authorization/google">Continue with Google</a>`}
      ${login&&config.local&&html`<div className="or">Local demo</div>
        <button className="outline" disabled=${busy} onClick=${e=>submit(e,{username:'saurav@crest.test',password:'CrestDemo!2026'})}>${icon('home')} Explore demo account</button>
        <div className="demoRoles">
          <button className="link" disabled=${busy} onClick=${e=>submit(e,{username:'teller@crest.test',password:'CrestBranch!2026'})}>${icon('activity')} Teller desk</button>
          <button className="link" disabled=${busy} onClick=${e=>submit(e,{username:'admin@crest.test',password:'CrestAdmin!2026'})}>${icon('shield')} Admin dashboard</button>
        </div>`}
      <div className="switch">${login?'New to Crest Bank? ':''}<button className="link" disabled=${busy} onClick=${()=>{if(!login&&config.signedIn)location.replace('/');else change(login?'REGISTER':'LOGIN')}}>${login?'Create account':config.signedIn?'Back to overview':'Back to sign in'}</button></div>
    </div></section></main>`;
}
function Chat() {
  const [messages,set]=useState([]),[busy,wait]=useState(false);
  async function ask(question) {
    if(!question.trim()||busy)return;
    wait(true);
    set([...messages,{question}]);
    try { const {answer}=await api('/api/chat',{question}); set([...messages,{question,answer}]); }
    catch(e){ set([...messages,{question,answer:e.message}]); }
    finally { wait(false); }
  }
  useEffect(()=>{
    if(messages.length)document.querySelector('.thread')?.lastElementChild?.scrollIntoView({block:'nearest'});
  },[messages]);
  return html`<section className="panel chat"><h3>${icon('star')} Crest Assistant</h3>
    <p>AI answers based on the Crest guide. Don’t share private details or codes.</p>
    <div className="thread">${!messages.length&&['How do I set a savings goal?','View EMI repayment schedule','View my security history','How do I reset my PIN?','What are the transfer limits?','How do I receive money?'].map(q=>html`<button key=${q} className="outline" onClick=${()=>ask(q)}>${q}</button>`)}
    ${messages.map(({question,answer},i)=>html`<div key=${i}><div className="bubble">${question}</div><p>${answer||'Checking the guide…'}</p></div>`)}</div>
    <form onSubmit=${e=>{e.preventDefault();ask(e.target.elements.question.value);e.target.reset()}}>
      <input name="question" placeholder="Ask a banking question" maxLength="500" required aria-label="Question"/>
      <button aria-label="Send" disabled=${busy}>${icon('arrow')}</button></form></section>`;
}
function ExpenseGroups(){
  const [groups,list]=useState(null),[id,select]=useState(''),[data,load]=useState(null);
  const [busy,wait]=useState(false),[error,fail]=useState(''),[deleting,confirm]=useState(false);
  const base='/api/groups',path=base+'/'+id;
  async function run(task){
    wait(true);fail('');
    try{await task()}catch(e){fail(e.message)}finally{wait(false)}
  }
  async function open(next){
    confirm(false);
    if(next)load(await api(base+'/'+next));
    else{list(await api(base));load(null)}
    select(next);
  }
  useEffect(()=>{run(()=>open(''))},[]);
  function create(e){
    e.preventDefault();
    const {title,names}=Object.fromEntries(new FormData(e.currentTarget));
    run(async()=>{
      const group=await api(base,{title,people:names.split(',').map(n=>n.trim())},true);
      await open(group.id);
    });
  }
  const book=data?.book,people=book?.people;
  function change(action,body){
    run(async()=>{
      await api(path+'/'+action+'?revision='+book.revision,body||{},!!body);
      await open(action==='remove'?'':id);
    });
  }
  function add(e){
    e.preventDefault();
    const form=new FormData(e.currentTarget);
    change('expense',{revision:book.revision,label:form.get('label'),amount:Math.round(Number(form.get('amount'))*100),
      payer:Number(form.get('payer')),weights:form.getAll('weight').map(Number)});
  }
  return html`<section className="panel">
    <div className="between"><h3>${book?book.title:'Shared expenses'}</h3>
      <button className="link" disabled=${busy} onClick=${()=>run(()=>open(id))}>Refresh</button></div>
    <p>Private checklist only. Recording an expense or repayment never transfers money or contacts anyone.</p>
    ${error&&html`<p role="alert" className="error">${error}</p>`}
    ${!book?html`<div className="depositGrid">
      <form onSubmit=${create}>
        <${Field} name="title" label="Group name" placeholder="Weekend trip" maxLength="48"/>
        <${Field} name="names" label="People, separated by commas" placeholder="Me, Maya, Ravi" maxLength="406"/>
        <small>Use 2–12 distinct names, including your own.</small>
        <button disabled=${busy}>Create group</button>
      </form>
      <div><h3>Your groups</h3>
        ${groups?.length===0&&html`<p>No groups yet.</p>`}
        ${groups?.map(g=>html`<div key=${g.id}><button className="link" disabled=${busy}
          onClick=${()=>run(()=>open(g.id))}>${g.title}</button></div>`)}
      </div>
    </div>`:html`<div>
      <button className="link" disabled=${busy} onClick=${()=>run(()=>open(''))}>Back to groups</button>
      <div className="depositGrid">
        <form onSubmit=${add} key=${book.revision}>
          <${Field} label="Expense name" name="label" maxLength="48" placeholder="Dinner"/>
          <${Field} label="Total (₹)" name="amount" type="number" min="0.01" step="0.01" max="1000000"/>
          <label>Paid by<select className="field" name="payer">
            ${people.map((p,i)=>html`<option key=${i} value=${i}>${p}</option>`)}</select></label>
          <small>Leave each share at 1 for an equal split. Use 2 for a double share or 0 to exclude someone.</small>
          <div className="weights">${people.map((p,i)=>html`<${Field} key=${i} label=${p+' shares'} name="weight"
            type="number" min="0" max="100" step="1" defaultValue="1"/>`)}</div>
          <button disabled=${busy}>Add expense</button>
        </form>
        <div><h3>Group balances</h3>
          ${people.map((p,i)=>html`<div className="adminRow between" key=${i}><b>${p}</b>
            <span>${book.balances[i]===0?'Settled':(book.balances[i]>0?'Gets back ':'Owes ')+money(Math.abs(book.balances[i]))}</span></div>`)}
          <h3>Suggested repayments</h3>
          ${!data.steps?html`<p>Suggestions unavailable. Refresh to retry.</p>`:data.steps.length===0?
            html`<p>All settled.</p>`:data.steps.map((s,i)=>html`<article className="adminRow" key=${i}>
              <p>${people[s.debtor]} → ${people[s.creditor]} · ${money(s.amount)}</p>
              <button className="link" disabled=${busy} onClick=${()=>change('repay',s)}>Mark repaid</button></article>`)}
        </div>
      </div>
      <div className="between"><h3>Group history</h3>
        ${book.lines.some(l=>!l.undone)&&html`<button className="link" disabled=${busy} onClick=${()=>change('undo')}>Undo last entry</button>`}</div>
      ${book.lines.map(l=>html`<article className="adminRow" key=${l.id}>
        <b>${l.undone?'Undone · ':''}${l.label} · ${money(l.amount)}</b>
        <p>${people[l.payer]}${l.shares?' paid · '+people.map((p,i)=>p+': '+money(l.shares[i])).join(' · '):' → '+people[l.recipient]}</p>
        <small>${new Date(l.created).toLocaleString('en-IN',{timeZone:'Asia/Kolkata'})} IST</small>
      </article>`)}
      ${deleting?html`<div className="between"><button disabled=${busy} onClick=${()=>change('remove')}>Delete group and history</button>
        <button className="link" disabled=${busy} onClick=${()=>confirm(false)}>Keep group</button></div>`:
        html`<button className="link" disabled=${busy} onClick=${()=>confirm(true)}>Remove group</button>`}
    </div>`}
  </section>`;
}
function Receive({owner}){
  const [groups,toggle]=useState(false);
  return html`<div><div className="goalActions receiveTabs">
    <button className="link" aria-pressed=${!groups} onClick=${()=>toggle(false)}>Payment requests</button>
    <button className="link" aria-pressed=${groups} onClick=${()=>toggle(true)}>Split expenses</button></div>
    ${groups?html`<${ExpenseGroups}/>`:html`<${Requests} owner=${owner}/>`}</div>`;
}
function Requests({owner}){
  const [items,list]=useState(null),[page,setPage]=useState(0),[version,refresh]=useState(0);
  const [id,newId]=useState(()=>crypto.randomUUID()),[busy,wait]=useState(false);
  const [error,fail]=useState(''),[notice,notify]=useState(''),[selected,select]=useState(null);
  useEffect(()=>{
    let active=true;
    list(null);select(null);
    api('/api/requests?page='+page).then(data=>{if(active)list(data)}).catch(e=>{if(active)fail(e.message)});
    return ()=>{active=false};
  },[page,version]);
  async function submit(event,item,action){
    event.preventDefault();
    const form=event.currentTarget;
    const data=action&&action!=='PAY'?{}:Object.fromEntries(new FormData(form));
    wait(true);fail('');notify('');
    try{
      if(item){
        await api('/api/requests/'+item.id,{...data,action});
        notify({PAY:'Payment complete. See Activity for the receipt.',CANCEL:'Request cancelled.',DECLINE:'Request declined.'}[action]);
      }else{
        await api('/api/requests',{...data,id},true);
        form.reset();newId(crypto.randomUUID());notify('Request sent. No money has moved.');
      }
      setPage(0);refresh(v=>v+1);
    }catch(e){fail(e.message)}finally{wait(false)}
  }
  return html`<div>
    ${error&&html`<p className="error" role="alert">${error}</p>`}
    ${notice&&html`<p className="notice" role="status">${notice}</p>`}
    <div className="depositGrid">
      <section className="panel"><h3>Request money</h3>
        <p>To receive a transfer directly, share your Crest email: <b>${owner.email}</b></p>
        <form onSubmit=${e=>submit(e)}>
          <${Field} name="email" label="Request from" type="email" placeholder="Customer’s Crest email"/>
          <${Field} name="amount" label="Amount (₹)" type="number" min="0.01" max="10000" step="0.01"/>
          <${Field} name="note" label="Note (optional)" maxLength="100" required=${false}/>
          <button disabled=${busy}>Send request</button>
        </form>
      </section>
      <section className="panel"><div className="between"><h3>Payment requests</h3>
        <button className="link" disabled=${busy} onClick=${()=>{fail('');setPage(0);refresh(v=>v+1)}}>Refresh</button></div>
        <p>Only pay requests you recognise. Receiving money never requires your PIN.</p>
        ${!items&&!error&&html`<p>Loading requests…</p>`}
        ${items?.length===0&&html`<p>No requests on this page.</p>`}
        ${items?.map(item=>html`<article key=${item.id} className="adminRow">
          <div className="between"><b>${money(item.paise)}</b><small>${item.status}</small></div>
          <p>${item.incoming?'Requested by ':'You requested from '}${item.email}</p>
          ${item.note&&html`<p>${item.note}</p>`}
          <small>${new Date(item.date).toLocaleString('en-IN',{timeZone:'Asia/Kolkata'})} IST</small>
          ${item.paymentId&&html`<p>Reference: ${item.paymentId}</p>`}
          ${item.status==='PENDING'&&(item.incoming?selected===item.id?html`<form onSubmit=${e=>submit(e,item,'PAY')}>
            <b>Send ${money(item.paise)} to ${item.email}?</b>${pinField}
            <button disabled=${busy}>Confirm payment</button>
            <button className="link" disabled=${busy} type="button" onClick=${()=>select(null)}>Back</button>
          </form>`:html`<div className="between">
            ${owner.hasPin?html`<button className="link" disabled=${busy} onClick=${()=>select(item.id)}>Review and pay</button>`:html`<p>Set a PIN in Security to pay.</p>`}
            <button className="link" disabled=${busy} onClick=${e=>submit(e,item,'DECLINE')}>Decline</button></div>`:
            html`<div><button className="link" disabled=${busy} onClick=${e=>submit(e,item,'CANCEL')}>Cancel request</button></div>`)}
        </article>`)}
        ${items&&(page>0||items.length===20)&&html`<div className="between">
          <button className="link" disabled=${busy||!page} onClick=${()=>setPage(page-1)}>Previous</button>
          <button className="link" disabled=${busy||items.length<20} onClick=${()=>setPage(page+1)}>Next</button></div>`}
      </section>
    </div></div>`;
}
function Send({done,close,teller}) {
  const [operation,choose]=useState('DEPOSIT');
  const [email,update]=useState(''),[payees,list]=useState([]),[message,notify]=useState('');
  const [id]=useState(()=>crypto.randomUUID()),[error,set]=useState(''),[busy,wait]=useState(false);
  useEffect(()=>{
    if(!teller)api('/api/beneficiaries').then(list).catch(e=>set(e.message));
  },[teller]);
  const saved=payees.find(p=>p.email===email.trim().toLowerCase());
  function recipient(value){update(value);set('');notify('');}
  async function manage() {
    wait(true);set('');notify('');
    try {
      if(saved) {
        list(await api('/api/beneficiaries/'+saved.id+'/remove',{}));
        update('');notify('Beneficiary removed.');
      } else {
        list(await api('/api/beneficiaries',{email}));
        notify('Beneficiary saved. No money has been sent.');
      }
    } catch(e){set(e.message);}
    finally{wait(false);}
  }
  async function submit(e) {
    e.preventDefault();
    const data=Object.fromEntries(new FormData(e.currentTarget));
    wait(true);
    try {await api(teller?'/api/teller/'+operation:'/api/transfers',{...data,id},true);done(id);}
    catch(e){set(e.message);wait(false);}
  }
  return html`<section className="panel narrow"><h3>${teller?'Branch cash desk':'Internal transfer'}</h3>
    <p>${teller?'Verify customer identity and match the cash receipt before posting.':config.local?'Demo recipient: maya@crest.test · PIN: 483920':'Send up to ₹10,000 to another Crest customer.'}</p>
    <form onSubmit=${submit}>
      ${teller&&html`<label>Operation<select className="field" value=${operation} onChange=${e=>choose(e.target.value)}>
        <option value="DEPOSIT">Cash deposit</option><option value="WITHDRAWAL">Cash withdrawal</option></select></label>`}
      ${!teller&&payees.length>0&&html`<label>Saved beneficiaries
        <select className="field" value=${saved?.email||''} disabled=${busy} onChange=${e=>recipient(e.target.value)}>
          <option value="">Enter a new recipient</option>
          ${payees.map(p=>html`<option key=${p.id} value=${p.email}>${p.name} · ${p.email}${p.available?'':' (unavailable)'}</option>`)}
        </select></label>`}
      <${Field} label=${teller?'Customer email':'Recipient email'} type="email" name="recipient" placeholder="Customer’s Crest email" symbol="mail" value=${email} onChange=${e=>recipient(e.target.value)}/>
      ${!teller&&html`<div className="payee"><button type="button" className="link" disabled=${busy||!email.trim()} onClick=${manage}>${saved?'Remove beneficiary':'+ Save beneficiary'}</button>
        ${message&&html`<p role="status">${message}</p>`}</div>`}
      ${saved&&html`<${ProductHistory} key=${saved.id} path=${'/api/beneficiaries/'+saved.id+'/history'} title="Last 5 transfers to this beneficiary"/>`}
      <${Field} label="Amount (₹ INR)" type="number" name="amount" min="0.01" max="10000" step="0.01" placeholder="0.00"/>
      <${Field} label=${teller?'Receipt number':'Note (optional)'} name="memo" required=${teller} maxLength="100" placeholder=${teller?'e.g. BRANCH-123456':'What’s this for?'}/>
      ${pinField}
      ${error&&html`<div className="error" role="alert">${error}</div>`}
      <button disabled=${busy||saved?.available===false}>${busy?'Please wait…':teller?'Confirm '+operation.toLowerCase():'Confirm transfer'} ${icon('send')}</button>
      <button type="button" className="link" onClick=${close}>Cancel</button>
    </form></section>`;
}
function Receipt({id}){
  const [busy,wait]=useState(false),[error,fail]=useState('');
  async function download(){
    wait(true);fail('');
    try{
      const file=await api('/api/receipts/'+id,{});
      const link=document.createElement('a');
      link.href=URL.createObjectURL(file);
      link.download='Crest-receipt-'+id+'.pdf';link.click();
      setTimeout(()=>URL.revokeObjectURL(link.href),30000);
    }catch(e){fail(e.message)}finally{wait(false)}
  }
  return html`<button className="link" disabled=${busy} onClick=${download}>${busy?'Preparing…':'Download PDF receipt'}</button>
    ${error&&html`<p role="alert" className="error">${error}</p>`}`;
}
function VerifyReceipt(){
  const [busy,wait]=useState(false),[message,show]=useState('');
  async function check(e){
    const file=e.target.files[0];
    if(!file)return;
    e.target.value='';wait(true);show('Checking…');
    try{
      if(file.size>2*1024*1024)throw Error('Choose a receipt smaller than 2 MB.');
      const hash=await crypto.subtle.digest('SHA-256',await file.arrayBuffer());
      const digest=Array.from(new Uint8Array(hash),b=>b.toString(16).padStart(2,'0')).join('');
      const result=await api('/api/receipts/verify',{digest});
      show(result.matched?'Receipt matches transaction '+result.reference:'No matching receipt for this account.');
    }catch(e){show(e.message)}finally{wait(false)}
  }
  return html`<details><summary>Verify a PDF receipt</summary>
    <p>Only a fingerprint is sent to Crest Bank. The file stays in your browser.</p>
    <input aria-label="Choose receipt" type="file" accept=".pdf" disabled=${busy} onChange=${check}/>
    <p role="status">${message}</p></details>`;
}
function Statements(){
  const today=new Intl.DateTimeFormat('en-CA',{timeZone:'Asia/Kolkata',year:'numeric',month:'2-digit'}).formatToParts(new Date());
  const current=['year','month'].map(type=>today.find(p=>p.type===type).value).join('-');
  const [month,choose]=useState(current),[busy,wait]=useState(''),[error,fail]=useState('');
  async function download(format) {
    wait(format);fail('');
    try {
      const started=Date.now();
      const res=await fetch('/api/statements/'+format+'?month='+encodeURIComponent(month));
      if(res.status===401){clearSession();return;}
      if(!res.ok)throw Error((await res.json()).message||'Unable to prepare the statement.');
      activity(started);
      const href=URL.createObjectURL(await res.blob());
      const link=document.createElement('a');
      link.href=href;link.download='Crest-'+month+'.'+format;link.click();
      setTimeout(()=>URL.revokeObjectURL(href),30000);
    }catch(e){fail(e.message);}
    finally{wait('');}
  }
  return html`<section className="panel statements"><h3>Monthly statement</h3>
    <div className="exports"><input className="field" aria-label="Statement month" type="month" value=${month} max=${current} onChange=${e=>choose(e.target.value)}/>
      ${['pdf','xls'].map(f=>html`<button key=${f} disabled=${!!busy||!month||month>current} onClick=${()=>download(f)}>${busy===f?'Preparing…':f==='pdf'?'PDF':'Excel'}</button>`)}</div>
    <${VerifyReceipt}/>
    ${error&&html`<p role="alert" className="error">${error}</p>`}</section>`;
}
function ProductHistory({path,title='View payment history'}){
  const [open,toggle]=useState(false),[items,show]=useState(null),[error,fail]=useState('');
  useEffect(()=>{
    if(!open)return;
    let active=true;
    api(path).then(data=>{if(active)show(data)}).catch(e=>{if(active)fail(e.message)});
    return ()=>{active=false};
  },[open,path]);
  return html`<div className="paymentHistory">
    <button type="button" className="link" aria-expanded=${open}
      onClick=${()=>{show(null);fail('');toggle(!open)}}>${open?'Hide history':title}</button>
    ${open&&html`<div aria-live="polite">
      ${error?html`<p className="error">${error}</p>`:!items?'Loading history…':!items.length?'No payments yet.':
        items.map(item=>html`<details key=${item.id}>
          <summary>${item.label} · ${item.paise>0?'+':''}${money(item.paise)}</summary>
          <p>${new Date(item.date).toLocaleString('en-IN',{timeZone:'Asia/Kolkata'})} IST<br/>Reference: ${item.id}</p>
        </details>`)}
    </div>`}
  </div>`;
}
function DepositComparison(){
  const [quote,show]=useState(null),[saved,list]=useState(null),[busy,wait]=useState(false);
  const [error,fail]=useState(''),[notice,notify]=useState('');
  async function run(task){
    wait(true);fail('');notify('');
    try{await task()}catch(e){fail(e.message)}finally{wait(false)}
  }
  async function reload(){list(await api('/api/quotes'))}
  function compare(e){
    e.preventDefault();
    const {kind,amount}=Object.fromEntries(new FormData(e.currentTarget));
    run(async()=>show(await api('/api/quotes',{kind,amount:Math.round(Number(amount)*100)})));
  }
  function save(){
    const {kind,amount}=quote.input;
    run(async()=>{
      show(await api('/api/quotes',{kind,amount,save:true}));
      notify('Saved today’s estimate. No money moved.');
      await reload();
    });
  }
  function remove(id){
    run(async()=>{
      await api('/api/quotes/'+id+'/remove',{});
      if(quote?.id===id)show(null);
      await reload();
    });
  }
  const label=q=>q.input.kind+' · '+money(q.input.amount)+(q.input.kind==='RD'?' monthly':' once')+
    ' · '+q.input.rateBps/100+'% p.a. · '+q.input.opened+' IST';
  return html`<section className="panel statements"><details>
    <summary>Compare deposit returns</summary>
    <p>Estimate maturity payouts without opening a deposit. Recurring estimates assume every instalment is paid on time.</p>
    <form className="exports" onSubmit=${compare} onChange=${()=>{show(null);notify('')}}>
      <label>Deposit type<select className="field" name="kind" disabled=${busy}>
        <option value="FD">Fixed · one-time</option><option value="RD">Recurring · monthly</option></select></label>
      <${Field} label="Contribution (₹)" type="number" name="amount" min="100" max="1000000" step="0.01" defaultValue="1000" disabled=${busy}/>
      <button disabled=${busy}>Compare terms</button>
    </form>
    <button className="link" disabled=${busy} onClick=${()=>run(reload)}>Saved comparisons</button>
    ${error&&html`<p role="alert" className="error">${error}</p>`}
    ${notice&&html`<p role="status">${notice}</p>`}
    ${saved?.length===0&&html`<p>No saved comparisons.</p>`}
    ${saved?.map(q=>html`<div className="between" key=${q.id}>
      <button className="link" disabled=${busy} onClick=${()=>{show(q);notify('')}}>${label(q)}</button>
      <button className="link" disabled=${busy} onClick=${()=>remove(q.id)}>Remove</button></div>`)}
    ${quote&&html`<div><h3>${label(quote)}</h3>
      ${quote.terms.map(t=>html`<div className="adminRow" key=${t.months}>
        <div className="between"><b>${t.months} months · ${t.maturity}</b><strong>${money(t.principal+t.interest)}</strong></div>
        <small>Principal ${money(t.principal)} + interest ${money(t.interest)}</small></div>`)}
      ${!quote.id&&html`<button disabled=${busy} onClick=${save}>Save comparison</button>`}
    </div>`}
  </details></section>`;
}
function Deposits(){
  const [plans,list]=useState(null),[kind,choose]=useState('FD'),[id,newId]=useState(()=>crypto.randomUUID());
  const [action,select]=useState(null),[busy,wait]=useState(false),[error,fail]=useState(''),[notice,notify]=useState('');
  const rd=kind==='RD';
  useEffect(()=>{api('/api/deposits').then(list).catch(e=>fail(e.message))},[]);
  function start(plan,type){select({plan,type});notify('');fail('');}
  async function submit(e){
    e.preventDefault();
    const values=Object.fromEntries(new FormData(e.currentTarget));
    wait(true);fail('');notify('');
    try {
      if(action){
        const {plan,type}=action;
        list(await api('/api/deposits/'+plan.id,{action:type,paid:plan.paid,pin:values.pin},true));
        notify(type==='PAY'?'Instalment paid.':'Deposit closed. Your savings account has been credited.');
        select(null);
      }else{
        list(await api('/api/deposits',{...values,months:Number(values.months),kind,id},true));
        newId(crypto.randomUUID());
        notify('Deposit opened and first contribution recorded.');
      }
    }catch(e){fail(e.message);}
    finally{wait(false);}
  }
  const selected=action?.plan;
  return html`<div className="depositGrid">
    <section className="panel">
      ${notice&&html`<p className="notice" role="status">${notice}</p>`}
      ${error&&html`<p className="error" role="alert">${error}</p>`}
      <form key=${action?selected.id+action.type:id} onSubmit=${submit}>
        ${action?html`<h3>${action.type==='PAY'?'Pay instalment':selected.mature?'Redeem deposit':'Close early'}</h3>
          <b>${selected.kind} · ${selected.id.slice(-8)}</b>
          <p>${action.type==='PAY'?'Debit '+money(selected.amount)+' from savings.':selected.mature?
          'Receive '+money(selected.principal+selected.interest)+' including interest.':
          'Receive '+money(selected.principal)+' in principal. Closing early forfeits all interest.'}</p>`:
        html`<h3>Open a deposit</h3>
          <label>Deposit type<select className="field" value=${kind} onChange=${e=>choose(e.target.value)}>
            <option value="FD">Fixed · 6.5% p.a.</option><option value="RD">Recurring · 6% p.a.</option></select></label>
          <${Field} label=${rd?'Monthly instalment (₹)':'One-time amount (₹)'} name="amount" type="number" min="100" max="1000000" step="0.01" placeholder="Minimum ₹100"/>
          <label>Term<select className="field" name="months" defaultValue="12">
            ${[3,6,12,24,36].map(m=>html`<option value=${m} key=${m}>${m} months</option>`)}</select></label>
          <p>${rd?'Pay the first instalment now and the rest manually each month.':'The full amount leaves your savings account now.'} Redeem at maturity for simple interest on each contribution. Early closure returns principal only.</p>`}
        ${pinField}
        <button disabled=${busy||!plans}>${busy?'Processing…':action?'Confirm':'Open '+kind}</button>
        ${action&&html`<button type="button" disabled=${busy} className="link" onClick=${()=>{select(null);fail('')}}>Cancel</button>`}
      </form>
    </section>
    <section className="panel"><h3>Your deposits</h3>
      ${!plans&&!error&&html`<p>Loading…</p>`}
      ${plans?.length===0&&html`<p>Your fixed and recurring deposits will appear here.</p>`}
      ${plans?.map(p=>html`<article className="adminRow" key=${p.id}>
        <div className="between"><b>${p.kind} · ${p.id.slice(-8)}</b><strong>${money(p.principal)}</strong></div>
         <p>${p.rateBps/100}% p.a. · ${p.months} months · ${p.opened}</p>
         <${ProductHistory} key=${p.paid+':'+p.payout} path=${'/api/deposits/'+p.id+'/history'}/>
        ${p.payout?html`<p>Closed · ${money(p.payout)} credited</p>`:html`
          <p>Maturity: ${p.maturity}<br/>Interest at maturity on paid funds: ${money(p.interest)}</p>
          ${p.kind==='RD'&&html`<p>${p.paid}/${p.months} instalments paid${p.nextDue?' · Due '+p.nextDue:''}</p>`}
          <div className="between">
            ${p.payable&&html`<button className="link" disabled=${busy} onClick=${()=>start(p,'PAY')}>Pay ${money(p.amount)}</button>`}
            <button className="link" disabled=${busy} onClick=${()=>start(p,'CLOSE')}>${p.mature?'Redeem':'Close early'}</button>
          </div>`}
      </article>`)}
    </section>
  </div>`;
}
function Calculator(){
  const [amount,principal]=useState('500000'),[rate,interest]=useState('9'),[months,tenure]=useState('60');
  const [rows,setRows]=useState(null),[busy,wait]=useState(false),[error,fail]=useState('');
  const [page,setPage]=useState(0);
  const n=Number(months),r=Number(rate)/1200,p=Number(amount);
  const valid=p>=1&&p<=100000000&&rate!==''&&r>=0&&r<=0.1&&Number.isInteger(n)&&n>=1&&n<=480
    &&Math.round(p*100)/100===p&&Math.round(Number(rate)*100)/100===Number(rate);
  const request=React.useRef(0);
  useEffect(()=>{request.current++;setRows(null);fail('');wait(false);setPage(0)},[amount,rate,months]);
  async function schedule(){
    const id=++request.current;
    wait(true);fail('');
    try {
      const data=await api('/api/planning/schedule',{paise:Math.round(p*100),basisPoints:Math.round(Number(rate)*100),months:n});
      if(request.current===id)setRows(data);
    }catch(e){if(request.current===id)fail(e.message)}
    finally{if(request.current===id)wait(false)}
  }
  const emi=r===0?p/n:p*r/-Math.expm1(-n*Math.log1p(r));
  const total=r===0?p:emi*n;
  return html`<div><div className="summary"><section className="panel calculator">
    <h3>Loan details</h3>
    <${Field} label="Loan amount (₹)" type="number" min="1" max="100000000" step="0.01" value=${amount} onChange=${e=>principal(e.target.value)}/>
    <${Field} label="Annual interest (%)" type="number" min="0" max="120" step="0.01" value=${rate} onChange=${e=>interest(e.target.value)}/>
    <${Field} label="Tenure (months)" type="number" min="1" max="480" value=${months} onChange=${e=>tenure(e.target.value)}/>
    </section><section className="panel totals estimate" aria-live="polite"><h3>Estimated monthly EMI</h3>
    ${valid?html`<h2>${money(Math.round(emi*100))}</h2>
      <div>Principal<strong>${money(Math.round(p*100))}</strong></div>
      <div>Total interest<strong>${money(Math.round((total-p)*100))}</strong></div>
      <div>Total repayment<strong>${money(Math.round(total*100))}</strong></div>
      <small>Estimate only. Rounding may vary by a paise. No loan is created.</small>
      ${!rows&&html`<button disabled=${busy} onClick=${schedule}>${busy?'Calculating…':'View repayment schedule'}</button>`}
      ${error&&html`<p role="alert" className="error">${error}</p>`}`:
      html`<p>Enter ₹1 to ₹10 crore, 0–120% interest (up to two decimals) and 1–480 whole months.</p>`}
    </section></div>
    ${rows&&html`<section className="panel cashflow"><h3>Repayment schedule</h3>
      <div className="flowScroll"><table><thead><tr><th>Month</th><th>Principal</th><th>Interest</th><th>Balance</th></tr></thead>
      <tbody>${rows.slice(page*12,page*12+12).map(row=>html`<tr key=${row.month}><th scope="row">${row.month}</th>
        <td>${money(row.principal)}</td><td>${money(row.interest)}</td><td>${money(row.balance)}</td></tr>`)}</tbody></table></div>
      ${rows.length>12&&html`<div className="between"><button className="link" disabled=${page===0} onClick=${()=>setPage(page-1)}>Previous</button>
        <button className="link" disabled=${(page+1)*12>=rows.length} onClick=${()=>setPage(page+1)}>Next</button></div>`}
    </section>`}</div>`;
}
function Loans({admin=false}) {
  const [loans,setLoans]=useState(null),[page,setPage]=useState(0),[version,refresh]=useState(0);
  const [busy,wait]=useState(false),[error,fail]=useState(''),[notice,notify]=useState('');
  const [id,newId]=useState(()=>crypto.randomUUID()),[amount,change]=useState('50000'),[months,term]=useState(12);
  const [selected,select]=useState(null);
  useEffect(()=>{
    let active=true;
    setLoans(null);select(null);
    api('/api/loans?page='+page).then(rows=>{if(active)setLoans(rows)}).catch(e=>{if(active)fail(e.message)});
    return ()=>{active=false};
  },[version,page]);
  async function submit(e,loan) {
    e.preventDefault();
    const data=Object.fromEntries(new FormData(e.currentTarget));
    wait(true);fail('');notify('');
    try {
      if(admin) {
        await api('/api/admin/loans/'+loan.id,{approve:data.decision==='approve',reason:data.reason},true);
        notify(data.decision==='approve'?'Loan approved and credited to savings.':'Loan declined.');
      } else if(loan) {
        await api('/api/loans/'+loan.id+'/repay',{installment:loan.paid+1,pin:data.pin},true);
        notify('EMI paid from savings.');
      } else {
        await api('/api/loans',{id,amount,months,purpose:data.purpose,pin:data.pin},true);
        newId(crypto.randomUUID());notify('Application submitted for review.');
      }
      setPage(0);refresh(v=>v+1);
    }catch(e){fail(e.message);}
    finally{wait(false);}
  }
  const emi=Math.round(Number(amount)*100*0.0075/-Math.expm1(-months*Math.log1p(0.0075)));
  const canApply=!admin&&page===0&&loans&&!loans.some(l=>['PENDING','ACTIVE'].includes(l.status));
  return html`<div>
    ${notice&&html`<p className="notice" role="status">${notice}</p>`}
    ${error&&html`<p className="error" role="alert">${error}</p>`}
    <div className="depositGrid">
      ${canApply&&html`<section className="panel"><form onSubmit=${e=>submit(e,null)}>
        <h3>Personal loan</h3><p>9% annual interest on a reducing balance. Approval credits your savings account.</p>
        <${Field} label="Loan amount (₹)" name="amount" type="number" min="5000" max="500000" step="0.01" value=${amount} onChange=${e=>change(e.target.value)}/>
        <label>Term<select className="field" value=${months} onChange=${e=>term(Number(e.target.value))}>
          ${[6,12,24,36].map(m=>html`<option key=${m} value=${m}>${m} months</option>`)}</select></label>
        ${Number(amount)>=5000&&Number(amount)<=500000&&html`<div className="quote" aria-live="polite">
          <div className="between">Monthly EMI <strong>${money(emi)}</strong></div>
          <div className="between">Total repayment <b>${money(emi*months)}</b></div></div>`}
        <${Field} label="Purpose" name="purpose" minLength="3" maxLength="100" placeholder="e.g. Home repairs"/>
        ${pinField}
        <button disabled=${busy}>${busy?'Submitting…':'Apply for loan'}</button>
      </form></section>`}
      <section className="panel"><div className="between"><h3>${admin?'Loan applications':'My loans'}</h3>
        <button className="link" disabled=${busy} onClick=${()=>{fail('');notify('');refresh(v=>v+1)}}>Refresh</button></div>
        ${!loans&&!error&&html`<p>Loading loans…</p>`}
        ${loans?.length===0&&html`<p>No applications on this page.</p>`}
        ${loans?.map(loan=>html`<article key=${loan.id} className="adminRow">
          <div className="between"><b>${money(loan.principal)}</b><small className=${loan.status==='DECLINED'?'paused':'positive'}>${loan.status}</small></div>
          ${admin&&html`<p>${loan.email}</p>`}
          <p>${loan.submitted} · ${loan.purpose}</p>
          <p>${loan.months} months at 9% · ${money(loan.emi)} per month</p>
          ${loan.reason&&html`<p>Decision: ${loan.reason}</p>`}
          ${!admin&&['ACTIVE','PAID'].includes(loan.status)&&html`<${ProductHistory} key=${loan.paid} path=${'/api/loans/'+loan.id+'/history'}/>`}
          ${loan.status==='ACTIVE'&&html`<p>${loan.paid} of ${loan.months} paid · ${money((loan.months-loan.paid)*loan.emi)} remaining<br/>Next due: ${loan.nextDue}</p>`}
          ${((admin&&loan.status==='PENDING')||(!admin&&loan.status==='ACTIVE'))&&(selected===loan.id?
            html`<form onSubmit=${e=>submit(e,loan)}>
              ${admin?html`<label>Decision<select required name="decision" className="field" defaultValue="">
                <option disabled value="">Select a decision</option><option value="approve">Approve and credit ${money(loan.principal)}</option>
                <option value="decline">Decline application</option></select></label>
                <${Field} name="reason" label="Reason visible to customer" minLength="5" maxLength="200"/>`:
                html`<p>Pay instalment ${loan.paid+1} now. Paying ahead does not reduce the scheduled interest.</p>${pinField}`}
              <button disabled=${busy}>${admin?'Confirm decision':'Pay '+money(loan.emi)}</button>
              <button type="button" disabled=${busy} className="link" onClick=${()=>select(null)}>Cancel</button>
            </form>`:html`<button className="link" disabled=${busy} onClick=${()=>{select(loan.id);fail('');notify('')}}>${admin?'Review application':'Pay next EMI'} ${icon('arrow')}</button>`)}
        </article>`)}
        ${loans&&(page>0||loans.length===20)&&html`<div className="between">
          <button className="link" disabled=${busy||page===0} onClick=${()=>setPage(page-1)}>Previous</button>
          <button className="link" disabled=${busy||loans.length<20} onClick=${()=>setPage(page+1)}>Next</button></div>`}
      </section>
    </div>
  </div>`;
}
function Sessions() {
  const [busy,wait]=useState(false),[error,fail]=useState(''),[done,finish]=useState(false);
  const [events,show]=useState(null),[version,refresh]=useState(0),[historyError,historyFail]=useState('');
  useEffect(()=>{
    let active=true;
    show(null);historyFail('');
    api('/api/sessions/history').then(data=>{if(active)show(data)}).catch(e=>{if(active)historyFail(e.message)});
    return ()=>{active=false};
  },[version,done]);
  async function revoke(){
    wait(true);fail('');
    try{
      await api('/api/sessions/revoke-others',{});
      finish(true);
    }catch(e){fail(e.message)}
    finally{wait(false)}
  }
  return html`<section className="panel narrow">
    <h3>${icon('logout')} Other devices</h3>
    <p>End other sign-ins within five minutes of signing in here. This browser stays signed in.</p>
    ${error&&html`<p className="error" role="alert">${error}</p>`}
    ${done?html`<p className="notice" role="status">Other sessions signed out.</p>`:
      html`<button className="outline" disabled=${busy} onClick=${revoke}>Sign out other devices</button>`}
    <div className="between"><h3>Recent security activity</h3>
      <button className="link" disabled=${busy} onClick=${()=>refresh(v=>v+1)}>Refresh</button></div>
    ${historyError?html`<p className="error" role="alert">${historyError}</p>`:
      !events?html`<p>Loading activity…</p>`:events.length===0?html`<p>No security events yet.</p>`:
      events.map((item,i)=>html`<div className="adminRow" key=${i}>
        <b>${item.action}</b><br/><time dateTime=${item.date}>${new Date(item.date).toLocaleString('en-IN',{timeZone:'Asia/Kolkata'})} IST</time>
      </div>`)}
  </section>`;
}
function SecondFactor({login=false}) {
  const [enabled,setEnabled]=useState(null),[secret,setSecret]=useState(''),[backup,save]=useState('');
  const [error,fail]=useState(''),[busy,wait]=useState(false),[disable,remove]=useState(false);
  useEffect(()=>{
    if(!login)api('/api/mfa').then(result=>setEnabled(result.enabled)).catch(e=>fail(e.message));
  },[login]);
  async function request(action,values={}) {
    wait(true);fail('');
    try {
      const result=await api('/api/mfa/'+action,values);
      if(action==='verify')await openSession();
      if(action==='setup')setSecret(result.secret);
      if(action==='enable'){save(result.recovery);setEnabled(true);setSecret('');}
      if(action==='disable'){setEnabled(false);remove(false);}
    }catch(e){fail(e.message);}
    finally{wait(false);}
  }
  const prompt=login||disable||secret;
  const content=html`<section className="panel narrow">
    <h3>${icon('shield')}${login?'Verify your sign-in':'Authenticator app'}</h3>
    ${error&&html`<p className="error" role="alert">${error}</p>`}
    ${backup?html`<p>Two-step sign-in is on. Save this single-use recovery code somewhere private. Using it turns off two-step sign-in.</p>
      <code className="secret">${backup}</code><button onClick=${()=>save('')}>I saved my code</button>`:
    prompt?html`<form className="verify" onSubmit=${e=>{
      e.preventDefault();request(login?'verify':disable?'disable':'enable',{code:e.currentTarget.elements.code.value});
    }}>
      ${secret?html`<p>Add this setup key manually to your authenticator. Choose time-based codes and enter the six digits below.</p>
        <code className="secret">${secret}</code>`:html`<p>Enter a fresh six-digit code. If you lost access, your single-use recovery code will disable two-step sign-in.</p>`}
      <${Field} label=${secret?'Authenticator code':'Authenticator or recovery code'} name="code" autoComplete="one-time-code" maxLength=${secret?6:32} symbol="key"/>
      <button disabled=${busy}>${disable?'Disable two-step sign-in':login?'Verify and sign in':'Enable two-step sign-in'}</button>
      <button disabled=${busy} className="link" type="button" onClick=${async()=>{
        if(login)await signOut();
        else {setSecret('');remove(false);fail('');}
      }}>${login?'Back to sign in':'Cancel'}</button></form>`:
    enabled!==null&&html`<p>${enabled?'Two-step sign-in is on.':'Protect your account with a second code at sign-in.'}</p>
      <button className="outline" disabled=${busy} onClick=${()=>enabled?remove(true):request('setup')}>${enabled?'Turn off two-step sign-in':'Set up authenticator'}</button>`}
    </section>`;
  return login?html`<main className="auth"><section className="art">${brand}<h1>One more<br/>step.</h1></section>
    <section className="entry"><div>${content}</div></section></main>`:content;
}
function Verification({admin=false}) {
  const [items,list]=useState(null),[page,setPage]=useState(0),[version,refresh]=useState(0);
  const [error,fail]=useState(''),[busy,wait]=useState(false);
  useEffect(()=>{
    let active=true;
    list(null);
    api('/api/kyc?page='+page).then(data=>{if(active)list(data)}).catch(e=>{if(active)fail(e.message)});
    return ()=>{active=false};
  },[page,version]);
  async function submit(event,id) {
    event.preventDefault();wait(true);fail('');
    try {
      await api(admin?'/api/admin/kyc/'+id:'/api/kyc',admin?Object.fromEntries(new FormData(event.currentTarget)):{});
      setPage(0);refresh(v=>v+1);
    }catch(e){fail(e.message);}
    finally{wait(false);}
  }
  return html`<section className="panel"><div className="between"><h3>Demo KYC</h3>
    <button className="link" disabled=${busy} onClick=${()=>{fail('');refresh(v=>v+1)}}>Refresh</button></div>
    <p>Simulated identity review using a generated test reference. No real documents are collected.</p>
    ${error&&html`<p className="error" role="alert">${error}</p>`}
    ${!admin&&page===0&&items&&(!items.length||items[0].approved===false)&&html`<button disabled=${busy} onClick=${e=>submit(e,null)}>Submit demo KYC</button>`}
    ${admin&&items?.length===0&&html`<p>No review requests on this page.</p>`}
    ${items?.map(item=>html`<article className="adminRow" key=${item.id}>
      <div className="between"><b>${item.reference}</b><strong className=${item.approved===false?'paused':'positive'}>
        ${item.approved===null?'Pending':item.approved?'Approved':'Declined'}</strong></div>
      ${admin&&html`<p>${item.name} · ${item.email}</p>`}
      <small>${new Date(item.submitted).toLocaleString('en-IN',{timeZone:'Asia/Kolkata'})} IST</small>
      ${item.reason&&html`<p>${item.reason}</p>`}
      ${admin&&item.approved===null&&html`<form onSubmit=${e=>submit(e,item.id)}>
        <label>Decision<select className="field" name="approved" defaultValue="" required>
          <option value="" disabled>Choose a decision</option><option value="true">Approve</option><option value="false">Decline</option></select></label>
        <${Field} name="reason" label="Reason visible to customer" minLength="5" maxLength="200"/>
        <button disabled=${busy}>Save decision</button></form>`}
    </article>`)}
    ${items&&(page>0||items.length===20)&&html`<div className="between">
      <button className="link" disabled=${!page||busy} onClick=${()=>setPage(page-1)}>Previous</button>
      <button className="link" disabled=${busy||items.length<20} onClick=${()=>setPage(page+1)}>Next</button></div>`}
  </section>`;
}
function Wallet({owner}){
  const [wallet,load]=useState(null),[mode,choose]=useState('UPI'),[settings,edit]=useState(false);
  const [id,newId]=useState(()=>crypto.randomUUID()),[busy,wait]=useState(false);
  const [error,fail]=useState(''),[notice,notify]=useState('');
  useEffect(()=>{api('/api/wallet').then(load).catch(e=>fail(e.message))},[]);
  async function submit(event,action){
    event.preventDefault();
    const data=Object.fromEntries(new FormData(event.currentTarget));
    wait(true);fail('');notify('');
    try {
      if(action==='card'){
        load(await api('/api/wallet/card',{...data,frozen:data.frozen==='yes'},true));
        edit(false);notify('Virtual card settings saved.');
      }else if(action==='address'){
        load(await api('/api/wallet/upi',data));notify('Your Crest UPI address is ready.');
      }else{
        await api('/api/wallet/pay/'+mode,{...data,id},true);
        notify('Payment completed · '+id);newId(crypto.randomUUID());
        load(await api('/api/wallet'));
      }
    }catch(e){fail(e.message);}
    finally{wait(false);}
  }
  if(!wallet)return html`<p>${error||'Loading wallet…'}</p>`;
  const upi=mode==='UPI',available=upi?wallet.address:wallet.suffix&&!wallet.frozen;
  return html`<div>
    <p className="walletHint">Simulated payments between Crest accounts only. Use your transfer PIN.</p>
    ${error&&html`<p className="error" role="alert">${error}</p>`}
    ${notice&&html`<p className="notice" role="status">${notice}</p>`}
    <div className="depositGrid">
      <section className="panel"><h3>Pay with Crest</h3>
        <div className="switcher">${['UPI','CARD'].map(channel=>html`<button key=${channel} disabled=${busy}
          aria-pressed=${mode===channel} onClick=${()=>{choose(channel);fail('');notify('')}}>${channel==='UPI'?'UPI':'Debit card'}</button>`)}</div>
        ${upi&&!wallet.address?html`<form onSubmit=${e=>submit(e,'address')}>
          <p>Choose a permanent username. Your address will end in @crest.</p>
          <${Field} label="UPI username" name="handle" minLength="3" maxLength="24" placeholder="e.g. myname123"/>
          ${pinField}<button disabled=${busy}>Register address</button>
        </form>`:available?html`<form key=${id+mode} onSubmit=${e=>submit(e,'pay')}>
          ${upi&&html`<div className="quote">Your UPI address <b>${wallet.address}</b></div>`}
          <${Field} label=${upi?'Recipient UPI address':'Merchant’s Crest email'} name="recipient" type=${upi?'text':'email'}
            placeholder=${upi?'maya@crest':'market@crest.test'} maxLength="254"/>
          <${Field} label="Amount (₹)" name="amount" type="number" min="0.01" max="10000" step="0.01" placeholder="0.00"/>
          <${Field} label="Note (optional)" name="memo" required=${false} maxLength="100"/>
          ${pinField}<button disabled=${busy}>${busy?'Processing…':'Confirm payment'} ${icon('send')}</button>
        </form>`:html`<p>${wallet.frozen?'Unfreeze your card to make payments.':'Issue a virtual debit card to pay a Crest merchant.'}</p>`}
      </section>
      <section className="panel">
        <div className="virtualCard"><div className="between">${icon('card')}<b>Crest Bank</b></div>
          <small>VIRTUAL DEBIT · ${!wallet.suffix?'NOT ISSUED':wallet.frozen?'FROZEN':'ACTIVE'}</small>
          <strong>••••  ••••  ••••  ${wallet.suffix||'—'}</strong><span>${owner.name}</span>
        </div>
        ${wallet.suffix&&html`<div className="quote">Daily limit remaining <b>${money(Math.max(0,wallet.dailyLimit-wallet.spent))}</b></div>
          <p>Spent today: ${money(wallet.spent)} of ${money(wallet.dailyLimit)}. Limit resets at midnight IST.</p>`}
        ${!wallet.suffix||settings?html`<form onSubmit=${e=>submit(e,'card')}>
          <${Field} label="Daily card limit (₹)" name="limit" type="number" min="1" max="10000" step="0.01" defaultValue=${wallet.dailyLimit/100||2000}/>
          <label>Card status<select className="field" name="frozen" defaultValue=${wallet.frozen?'yes':'no'}>
            <option value="no">Active</option><option value="yes">Frozen</option></select></label>
          ${pinField}<button disabled=${busy}>${wallet.suffix?'Save card settings':'Issue virtual card'}</button>
          ${wallet.suffix&&html`<button className="link" disabled=${busy} type="button" onClick=${()=>edit(false)}>Cancel</button>`}
        </form>`:html`<button className="outline" onClick=${()=>edit(true)}>Manage card & limit</button>`}
      </section>
    </div></div>`;
}
function ReviewNotes({id,closed}){
  const [open,toggle]=useState(false),[rows,list]=useState(null),[page,setPage]=useState(0);
  const [busy,wait]=useState(false),[error,fail]=useState(''),[version,refresh]=useState(0);
  const path='/api/admin/alerts/'+id+'/notes';
  useEffect(()=>{
    if(!open)return;
    let active=true;
    list(null);fail('');
    api(path+'?page='+page).then(data=>{if(active)list(data)}).catch(e=>{if(active)fail(e.message)});
    return ()=>{active=false};
  },[open,path,page,version]);
  async function add(e){
    e.preventDefault();
    const form=e.currentTarget;
    wait(true);fail('');
    try{
      await api(path,Object.fromEntries(new FormData(form)));
      form.reset();setPage(0);refresh(v=>v+1);
    }catch(e){fail(e.message)}finally{wait(false)}
  }
  return html`<div>
    <button className="link" disabled=${busy} aria-expanded=${open} onClick=${()=>toggle(!open)}>
      ${open?'Hide reviewer notes':'Reviewer notes'}</button>
    ${open&&html`<div>
      ${error&&html`<p role="alert" className="error">${error}</p>`}
      ${rows?.length===0&&html`<p>No notes on this page.</p>`}
      ${rows?.map(row=>html`<div key=${row.id}><p>${row.note}</p>
        <small>${row.author} · ${new Date(row.date).toLocaleString('en-IN',{timeZone:'Asia/Kolkata'})} IST</small></div>`)}
      ${rows&&(page>0||rows.length===20)&&html`<div className="between">
        <button className="link" disabled=${busy||!page} onClick=${()=>setPage(page-1)}>Previous</button>
        <button className="link" disabled=${busy||rows.length<20} onClick=${()=>setPage(page+1)}>Next</button></div>`}
      ${!closed&&html`<form onSubmit=${add}>
        <${Field} label="Note for administrators only" name="note" minLength="3" maxLength="300"/>
        <button disabled=${busy}>Add note</button></form>`}
    </div>`}
  </div>`;
}
function Alerts(){
  const [status,filter]=useState('ALL');
  const [alerts,list]=useState(null),[page,setPage]=useState(0),[version,refresh]=useState(0);
  const [busy,wait]=useState(false),[error,fail]=useState('');
  useEffect(()=>{
    let active=true;
    list(null);fail('');
    api('/api/admin/alerts?page='+page+'&status='+status).then(rows=>{if(active)list(rows)}).catch(e=>{if(active)fail(e.message)});
    return ()=>{active=false};
  },[page,version,status]);
  async function resolve(e,id){
    e.preventDefault();wait(true);fail('');
    try {
      await api('/api/admin/alerts/'+id,Object.fromEntries(new FormData(e.currentTarget)));
      setPage(0);refresh(v=>v+1);
    }catch(e){fail(e.message);}
    finally{wait(false);}
  }
  return html`<section className="panel"><div className="between"><h3>Payment review</h3>
    <button className="link" disabled=${busy} onClick=${()=>refresh(v=>v+1)}>Refresh</button></div>
    <p>Payments of ₹5,000 or more and three or more payments in five minutes are flagged after posting. A review does not reverse a payment.</p>
    <div className="switcher" role="group" aria-label="Review status">
      ${['All','Open','Reviewed'].map(label=>html`<button key=${label} disabled=${busy}
        aria-pressed=${status===label.toUpperCase()} onClick=${()=>{filter(label.toUpperCase());setPage(0)}}>${label}</button>`)}
    </div>
    ${error&&html`<p className="error" role="alert">${error}</p>`}
    ${alerts?.length===0&&html`<p>No alerts on this page.</p>`}
    ${alerts?.map(a=>html`<article className="adminRow" key=${a.id}>
      <div className="between"><b>${a.operation} · ${money(a.amount)}</b><strong className=${a.resolution?'positive':'paused'}>${a.resolution?'Reviewed':'Open'}</strong></div>
      <p>${a.sender} → ${a.recipient}</p><b>${a.reason}</b>
      ${!a.reviewed&&html`<p><strong className=${a.priority==='High'?'paused':''}>${a.priority?a.priority+' priority':'Priority unavailable'}</strong>
        · ${a.recent}${a.recent===5?'+':''} payment${a.recent===1?'':'s'} in 5 minutes</p>`}
      <p>${new Date(a.date).toLocaleString('en-IN',{timeZone:'Asia/Kolkata'})} IST · ${a.id}</p>
      <${ReviewNotes} id=${a.id} closed=${!!a.reviewed}/>
      ${a.resolution?html`<p>${a.reviewer}: ${a.resolution}</p>
        <small>Reviewed ${new Date(a.reviewed).toLocaleString('en-IN',{timeZone:'Asia/Kolkata'})} IST</small>`:html`<form onSubmit=${e=>resolve(e,a.id)}>
        <${Field} label="Review outcome" name="resolution" minLength="5" maxLength="200"/>
        <button disabled=${busy}>Mark reviewed</button></form>`}
    </article>`)}
    ${alerts&&(page>0||alerts.length===20)&&html`<div className="between">
      <button className="link" disabled=${!page||busy} onClick=${()=>setPage(page-1)}>Previous</button>
      <button className="link" disabled=${alerts.length<20||busy} onClick=${()=>setPage(page+1)}>Next</button></div>`}
  </section>`;
}
function Navigation({items,current,go,busy=false}){
  const [open,toggle]=useState(false);
  const menu=React.useRef(null);
  function choose(id){
    go(id);toggle(false);
    if(open)requestAnimationFrame(()=>document.querySelector('.desk h2')?.focus());
  }
  return html`<aside onKeyDown=${e=>{
    if(open&&e.key==='Escape'){toggle(false);menu.current.focus()}
  }}>
    ${brand}
    <button className="menuToggle" ref=${menu} aria-expanded=${open} aria-controls="sections"
      onClick=${()=>toggle(!open)}>${icon(open?'close':'menu')} ${open?'Close':'Menu'}</button>
    <nav id="sections" aria-label="Banking" className=${open?'expanded':''}>
      ${items.map(([id,symbol,label])=>html`<button key=${String(id)} disabled=${busy}
        aria-current=${current===id?'page':undefined} className=${current===id?'active':''}
        onClick=${()=>choose(id)}>${icon(symbol)}${label}</button>`)}
    </nav>
    <button className="out" onClick=${signOut} aria-label="Sign out">${icon('logout')}<span>Sign out</span></button>
  </aside>`;
}
function Support({admin=false}){
  const [rows,list]=useState(null),[page,setPage]=useState(0),[version,refresh]=useState(0);
  const [selected,select]=useState(null),[thread,show]=useState(null),[error,fail]=useState('');
  const [busy,wait]=useState(false),[creating,create]=useState(false),[id,newId]=useState(()=>crypto.randomUUID());
  const date=value=>new Date(value).toLocaleString('en-IN',{timeZone:'Asia/Kolkata'})+' IST';
  useEffect(()=>{
    let active=true;
    list(null);show(null);fail('');
    const path='/api/support';
    Promise.all([api(path+'?page='+page),selected?api(path+'/'+selected):null]).then(([items,detail])=>{
      if(active){list(items);show(detail)}
    }).catch(e=>{if(active)fail(e.message)});
    return ()=>{active=false};
  },[page,version,selected]);
  async function submit(e){
    e.preventDefault();
    const fields=Object.fromEntries(new FormData(e.currentTarget));
    const action=e.nativeEvent.submitter?.value||'REPLY';
    wait(true);fail('');
    try{
      if(creating){
        await api('/api/support',{...fields,id});
        create(false);select(id);newId(crypto.randomUUID());setPage(0);
      }else{
        await api('/api/support/'+selected,{...fields,action,revision:thread.revision});
      }
      refresh(v=>v+1);
    }catch(e){fail(e.message)}finally{wait(false)}
  }
  function navigate(next){create(false);select(null);setPage(next);fail('')}
  const message=html`<label>Message<textarea className="field" required name="body" rows="4" minLength="3" maxLength="600"/></label>
    <small>Never share passwords, PINs or verification codes.</small>`;
  return html`<section className="panel">
    <div className="between"><h3>${admin?'Support queue':'Your cases'}</h3>
      <button className="link" disabled=${busy} onClick=${()=>refresh(v=>v+1)}>Refresh</button></div>
    ${error&&html`<p role="alert" className="error">${error}</p>`}
    ${!admin&&!creating&&!selected&&html`<button className="link" onClick=${()=>create(true)}>+ New case</button>`}
    ${(creating||selected)&&html`<button className="link" disabled=${busy} onClick=${()=>navigate(page)}>Back to cases</button>`}
    ${creating?html`<form onSubmit=${submit}>
      <label>Topic<select className="field" name="topic">
        ${['PAYMENT','SECURITY','LOAN','DEPOSIT','OTHER'].map(t=>html`<option key=${t} value=${t}>${t}</option>`)}
      </select></label>${message}<button disabled=${busy}>Submit case</button></form>`:
    selected?thread&&html`<div>
      <h3>Case ${selected.slice(0,8)} · ${thread.closed?'Resolved':'Open'}</h3>
      ${thread.messages.map((m,i)=>html`<article className="adminRow" key=${i}><b>${m.staff?'Support':'Customer'}</b>
        <p>${m.text}</p><small>${date(m.date)}</small></article>`)}
      <h4>Case history</h4>
      ${thread.events.map((ev,i)=>html`<p key=${i}>${ev.text} by ${ev.staff?'support':'customer'} · ${date(ev.date)}</p>`)}
      ${thread.closed?(!admin&&html`<form onSubmit=${submit}><button disabled=${busy} value="REOPEN">Reopen case</button></form>`):
        html`<form onSubmit=${submit}>${message}
          <button value="REPLY" disabled=${busy}>Send reply</button>
          ${admin&&html`<button value="RESOLVE" disabled=${busy}>Reply and resolve</button>`}</form>`}
    </div>`:html`<div>
      ${!rows&&!error&&html`<p>Loading cases…</p>`}
      ${rows?.length===0&&html`<p>No cases on this page.</p>`}
      ${rows?.map(row=>html`<article className="adminRow" key=${row.id}>
        <div className="between"><b>${row.topic} · ${row.id.slice(0,8)}</b>
          <button className="link" onClick=${()=>select(row.id)}>View case</button></div>
        <p>${row.team} · ${row.closed?'Resolved':row.due?'Response target: '+row.due+' IST':'Awaiting routing'}</p>
        <small>${admin?row.customer+' · ':''}${date(row.opened)}</small>
      </article>`)}
      ${rows&&(page>0||rows.length===20)&&html`<div className="between">
        <button className="link" disabled=${!page} onClick=${()=>navigate(page-1)}>Previous</button>
        <button className="link" disabled=${rows.length<20} onClick=${()=>navigate(page+1)}>Next</button></div>`}
    </div>`}
  </section>`;
}
const adminTabs=[
  [false,'user','Customers'],['loans','calculator','Loans'],['kyc','user','KYC review'],
  ['alerts','shield','Fraud alerts'],['support','mail','Support'],['security','lock','Security'],[true,'shield','Audit history']
];
function Admin({owner}) {
  const [subject,setSubject]=useState(null);
  const [history,showHistory]=useState(false),[page,setPage]=useState(0),[search,setSearch]=useState('');
  const [data,setData]=useState(null),[selected,select]=useState(null),[busy,setBusy]=useState(false);
  const [error,fail]=useState(''),[notice,notify]=useState(''),[version,refresh]=useState(0);
  useEffect(()=>{
    if(typeof history==='string')return;
    let active=true;
    setData(null);fail('');select(null);
    const endpoint=history?'history?'+(subject?'account='+subject.account+'&':''):'customers?search='+encodeURIComponent(search)+'&';
    api('/api/admin/'+endpoint+'page='+page).then(result=>{if(active)setData(result)})
      .catch(e=>{if(active)fail(e.message)});
    return ()=>{active=false};
  },[history,page,search,version,subject]);
  function switchTab(next,customer=null) {
    setSubject(customer);setData(null);
    showHistory(next);setPage(0);setSearch('');notify('');refresh(v=>v+1);
  }
  async function change(e) {
    e.preventDefault();
    const reason=new FormData(e.currentTarget).get('reason').trim();
    const {account,revision,suspended,email}=selected;
    setBusy(true);fail('');notify('');
    try {
      await api('/api/admin/customers/'+account+'/status',{revision,suspended:!suspended,reason},true);
      notify(email+(suspended?' reactivated.':' suspended.'));refresh(v=>v+1);
    } catch(e) {fail(e.message);}
    finally {setBusy(false);}
  }
  const directory=!history&&data?.customers?data:null;
  const events=history&&Array.isArray(data)?data:null;
  return html`<div className="workspace">
    <${Navigation} items=${adminTabs} current=${history} busy=${busy} go=${switchTab}/>
    <main className="desk"><header><h2 tabIndex="-1">${adminTabs.find(([id])=>id===history)[2]}</h2><div className="profile"><span>${icon('shield')}</span>${owner.name}</div></header>
      ${history==='support'?html`<${Support} admin=${true}/>`:history==='alerts'?html`<${Alerts}/>`:history==='security'?html`<div className="depositGrid"><${SecondFactor}/><${Sessions}/></div>`:history==='kyc'?html`<${Verification} admin=${true}/>`:history==='loans'?html`<${Loans} admin=${true}/>`:html`
      ${notice&&html`<p role="status" className="notice">${notice}</p>`}
      ${error&&html`<p role="alert" className="error">${error}</p>`}
      ${directory&&html`<section className="panel between counts"><b>${directory.total} total</b><b className="positive">${directory.total-directory.suspended} active</b><b>${directory.suspended} suspended</b></section>`}
      <section className="panel">
        ${history===true&&subject&&html`<div className="between"><b>${subject.email}</b>
          <button className="link" onClick=${()=>switchTab(true)}>Show all customers</button></div>`}
        ${!history&&html`<form className="lookup" onSubmit=${e=>{e.preventDefault();setSearch(e.target.elements.search.value.trim());setPage(0);notify('');refresh(v=>v+1)}}>
          <input className="field" type="search" name="search" aria-label="Find customers" maxLength="254" placeholder="Name or email address"/>
          <button disabled=${busy}>Search</button></form>`}
        ${!data&&!error&&html`<p>Loading…</p>`}
        ${directory?.customers.map(c=>html`<div key=${c.account} className="adminRow">
          <div className="between"><div><b>${c.name}</b><p>${c.email}</p><small className=${c.suspended?'paused':'positive'}>${c.suspended?'Suspended':'Active'}</small></div>
            <button disabled=${busy} className="link" onClick=${()=>{select(c);fail('');notify('')}}>${c.suspended?'Reactivate':'Suspend'}</button></div>
          <button className="link" disabled=${busy} onClick=${()=>switchTab(true,c)}>View account changes</button>
          ${selected?.account===c.account&&html`<form onSubmit=${change}>
            <p>${c.suspended?'Allow sign-in and transactions again?':'Block sign-in, transfers and cash activity? Existing sessions will be revoked.'}</p>
            <${Field} label="Reason for the audit record" name="reason" minLength="5" maxLength="250" placeholder="Enter at least five characters"/>
            <div className="between"><button className="link" type="button" disabled=${busy} onClick=${()=>select(null)}>Cancel</button>
              <button disabled=${busy}>${c.suspended?'Confirm reactivation':'Confirm suspension'}</button></div></form>`}
        </div>`)}
        ${events?.map(item=>html`<article className="adminRow" key=${item.id}>
          <b>${item.customer} · ${item.suspended?'Suspended':'Reactivated'}</b>
          <p>${item.reason}</p><small>${item.actor} · ${new Date(item.date).toLocaleString('en-IN',{timeZone:'Asia/Kolkata'})} IST</small>
        </article>`)}
        ${(events?.length===0||directory?.customers.length===0)&&html`<p>${history?'No account changes on this page.':'No matching customers.'}</p>`}
        ${data&&html`<div className="between"><button className="link" disabled=${busy||!page} onClick=${()=>setPage(page-1)}>Previous</button>
          <small>Page ${page+1}</small><button className="link" disabled=${busy||!(directory?.more||events?.length===20)} onClick=${()=>setPage(page+1)}>Next</button></div>`}
      </section>`}
    </main></div>`;
}
const tabs={Overview:'home',Activity:'activity','Send money':'send',Receive:'receive',Wallet:'card',Deposits:'deposits',Loans:'receive','EMI calculator':'calculator',Security:'shield',Assistant:'star',Support:'mail'};
function Bills({amount}){
  const [data,load]=useState(null),[busy,wait]=useState(false),[error,fail]=useState('');
  const [adding,edit]=useState(false),[removing,remove]=useState(null);
  async function update(path,body){
    wait(true);fail('');
    try{
      if(path)await api(path,body);
      edit(false);remove(null);
      load(await api('/api/bills'));
    }catch(e){fail(e.message)}finally{wait(false)}
  }
  useEffect(()=>{update()},[]);
  function add(e){
    e.preventDefault();
    const fields=Object.fromEntries(new FormData(e.currentTarget));
    update('/api/bills',{...fields,amount:Math.round(Number(fields.amount)*100)});
  }
  const unpaid=data?.items.filter(b=>!b.paid)||[];
  return html`<section className="panel statements">
    <div className="between"><h3>Monthly bills</h3>
      <button className="link" disabled=${busy} onClick=${()=>update()}>Refresh</button></div>
    ${error&&html`<p className="error" role="alert">${error}</p>`}
    ${data&&html`<p>${data.today} IST · ${unpaid.length} unpaid · ${amount(unpaid.reduce((total,b)=>total+b.amount,0))} remaining</p>`}
    <p>Marking a bill paid only updates this checklist. No money moves.</p>
    ${!adding?html`<button className="link" disabled=${busy} onClick=${()=>edit(true)}>+ Add bill reminder</button>`:
      html`<form onSubmit=${add}>
        <${Field} label="Bill name" name="label" maxLength="48" placeholder="Electricity"/>
        <${Field} label="Monthly amount (₹)" name="amount" type="number" min="0.01" max="10000000" step="0.01"/>
        <${Field} label="Due day (1–31)" name="day" type="number" min="1" max="31" step="1"/>
        <small>Shorter months use the last day of the month.</small>
        <div className="goalActions"><button disabled=${busy}>Save reminder</button>
          <button type="button" className="link" disabled=${busy} onClick=${()=>edit(false)}>Cancel</button></div>
      </form>`}
    ${data?.items.map(b=>html`<article className="adminRow" key=${b.id}>
      <div className="between"><b>${b.label}</b><strong>${amount(b.amount)}</strong></div>
      <p>${b.paid?'Marked paid':b.due<data.today?'Overdue':b.due===data.today?'Due today':'Due'} · ${b.due} IST</p>
      <div className="goalActions">
        <button className="link" disabled=${busy} onClick=${()=>update('/api/bills/'+b.id+'/mark',{due:b.due,paid:!b.paid})}>
          ${b.paid?'Undo paid':'Mark paid'}</button>
        <a href=${'/api/bills/'+b.id+'/calendar'} download="Crest-bill.ics">Download calendar</a>
        ${removing===b.id?html`<button className="link" disabled=${busy} onClick=${()=>update('/api/bills/'+b.id+'/remove',{})}>Confirm removal</button>
          <button className="link" disabled=${busy} onClick=${()=>remove(null)}>Keep</button>`:
          html`<button className="link" disabled=${busy} onClick=${()=>remove(b.id)}>Remove</button>`}
      </div></article>`)}
    ${data?.items.length>0&&html`<small>Import the .ics file into your calendar for 12 upcoming dates. Imported events do not sync with this checklist.</small>`}
  </section>`;
}
function Inbox({amount,setUnread}) {
  const [data,load]=useState(null),[page,setPage]=useState(0),[version,refresh]=useState(0);
  const [busy,wait]=useState(false),[error,fail]=useState('');
  useEffect(()=>{
    let active=true;
    load(null);fail('');
    api('/api/notifications?page='+page).then(result=>{
      if(active){load(result);setUnread(result.unread)}
    }).catch(e=>{if(active)fail(e.message)});
    return ()=>{active=false};
  },[page,version]);
  async function mark(id,through=false){
    wait(true);fail('');
    try{
      const result=await api('/api/notifications/'+id+'/read',{through});
      setUnread(result.unread);
      load({...data,unread:result.unread,items:data.items.map(n=>(
        (through?n.id<=id:n.id===id)?{...n,seen:true}:n))});
    }catch(e){fail(e.message)}
    finally{wait(false)}
  }
  return html`<section className="panel inbox">
    <div className="between"><h3>${data?data.unread+' unread':'Notifications'}</h3>
      <button className="link" disabled=${busy} onClick=${()=>{setPage(0);refresh(v=>v+1)}}>Refresh</button></div>
    ${error&&html`<p role="alert" className="error">${error}</p>`}
    ${data&&page===0&&data.unread>0&&data.items.length>0&&html`<button className="link" disabled=${busy}
      onClick=${()=>mark(data.items[0].id,true)}>Mark all as read</button>`}
    ${data?.items.length===0&&html`<p>No notifications yet.</p>`}
    ${data?.items.map(n=>html`<article key=${n.id} className="adminRow">
      <div className="between"><b>${!n.seen&&'● '}${n.title}</b>
        ${n.paise!==null&&html`<strong className=${n.paise>0?'positive':''}>${amount(n.paise)}</strong>`}</div>
      <p>${n.message}</p><div className="between">
        <small>${new Date(n.date).toLocaleString('en-IN',{timeZone:'Asia/Kolkata'})} IST</small>
        ${!n.seen&&html`<button className="link" disabled=${busy} onClick=${()=>mark(n.id)}>Mark as read</button>`}</div>
    </article>`)}
    ${data&&(page>0||data.more)&&html`<div className="between">
      <button className="link" disabled=${busy||!page} onClick=${()=>setPage(page-1)}>Newer</button>
      <button className="link" disabled=${busy||!data.more} onClick=${()=>setPage(page+1)}>Older</button></div>`}
  </section>`;
}
function ActivityFilters({apply}) {
  const [error,fail]=useState('');
  function submit(e) {
    e.preventDefault();
    const {query,from,to,direction}=Object.fromEntries(new FormData(e.currentTarget));
    if(from&&to&&from>to){fail('Choose an end date on or after the start date.');return;}
    fail('');
    apply({query:query.trim(),from:from||null,to:to||null,direction});
  }
  return html`<form className="activityFilters" onSubmit=${submit} onReset=${()=>{fail('');apply({})}}>
    <${Field} label="Search transactions" name="query" required=${false} maxLength="100" placeholder="Name, note or reference"/>
    <label>Direction<select className="field" name="direction">
      <option value="ALL">All transactions</option><option value="IN">Money in</option><option value="OUT">Money out</option>
    </select></label>
    <${Field} label="From (IST)" type="date" name="from" min="1900-01-01" max="9999-12-31" required=${false}/>
    <${Field} label="To (IST)" type="date" name="to" min="1900-01-01" max="9999-12-31" required=${false}/>
    ${error&&html`<p className="error" role="alert">${error}</p>`}
    <div><button type="submit">Search</button><button className="link" type="reset">Clear filters</button></div>
  </form>`;
}
function Budget(){
  const [data,load]=useState(null),[error,fail]=useState(''),[busy,wait]=useState(false);
  const [version,refresh]=useState(0),[editing,edit]=useState(false);
  useEffect(()=>{
    let active=true;
    load(null);fail('');
    api('/api/budget').then(result=>{if(active)load(result)}).catch(e=>{if(active)fail(e.message)});
    return ()=>{active=false};
  },[version]);
  async function save(amount){
    wait(true);fail('');
    try{
      if(amount===null)await api('/api/budget/remove',{});
      else await api('/api/budget',{paise:Math.round(Number(amount)*100)});
      edit(false);refresh(v=>v+1);
    }catch(e){fail(e.message)}finally{wait(false)}
  }
  if(!data)return error?html`<p className="error">${error} <button className="link" onClick=${()=>refresh(v=>v+1)}>Retry</button></p>`:html`<p>Loading monthly budget…</p>`;
  const {spending:{budget,spent,day},forecast:f}=data;
  return html`<section className="panel goal">
    <div className="between"><h3>Monthly spending</h3>
      ${!editing&&html`<button className="link" onClick=${()=>edit(true)}>${budget?'Edit budget':'+ Set monthly budget'}</button>`}</div>
    <small>Transfers, UPI and card payments through ${day} IST. Excludes cash withdrawals, deposits and loan payments.</small>
    <div className="between"><b>${money(spent)} spent</b>
      ${budget>0&&html`<span>${money(budget)} monthly budget</span>`}</div>
    ${budget>0&&html`<progress aria-label="Monthly budget used" max=${budget} value=${Math.min(spent,budget)}></progress>`}
    ${f?html`<div>
      <p>${f.change===0?'Same spending as this time last month.':money(Math.abs(f.change))+(f.change>0?' more':' less')+' than this time last month.'}</p>
      <p>At this pace: <b>${money(f.projected)}</b> by month-end.</p>
      ${budget>0&&html`<p className=${f.remaining<0?'error':'positive'}>${f.remaining<0?
        money(-f.remaining)+' over budget':money(f.remaining)+' remaining · '+money(f.daily)+' per day including today'}</p>`}
    </div>`:html`<p>Forecast temporarily unavailable.</p>`}
    ${editing&&html`<form onSubmit=${e=>{e.preventDefault();save(e.currentTarget.elements.limit.value)}}>
      <${Field} name="limit" label="Monthly budget (₹)" type="number" min="1" max="100000000" step="0.01" defaultValue=${budget?budget/100:''}/>
      <small>Repeats monthly. This is a reminder and does not block payments.</small>
      <div className="goalActions"><button disabled=${busy}>Save budget</button>
        <button type="button" className="link" disabled=${busy} onClick=${()=>{edit(false);fail('')}}>Cancel</button>
        ${budget>0&&html`<button type="button" className="link" disabled=${busy} onClick=${()=>save(null)}>Remove budget</button>`}
      </div></form>`}
    ${error&&html`<p role="alert" className="error">${error}</p>`}
  </section>`;
}
function CashFlow({months,hidden}) {
  const peak=Math.max(1,...months.flatMap(m=>[m.receivedPaise,m.spentPaise]));
  const label=new Intl.DateTimeFormat('en-IN',{month:'short',year:'numeric',timeZone:'Asia/Kolkata'});
  const net=months.reduce((sum,m)=>sum+m.receivedPaise-m.spentPaise,0);
  return html`<section id="cashflow" className="panel cashflow" aria-label="Six-month cash flow">
    <div className="between"><h3>Six-month cash flow</h3>
      ${!hidden&&html`<b>Net ${money(net)}</b>`}</div>
    ${hidden?html`<p>Show your balance to view cash flow.</p>`:html`
      <p>All account movements, including deposits and loans. The current month is in progress.</p>
      <div className="flowScroll"><table>
        <thead><tr><th>Month</th><th className="flowBars" aria-label="Comparison"></th>
          <th>Money in</th><th>Money out</th><th>Net</th></tr></thead>
        <tbody>${months.slice().reverse().map(m=>html`<tr key=${m.month}>
          <th scope="row">${label.format(new Date(m.month+'-01T00:00:00+05:30'))}</th>
          <td className="flowBars"><svg aria-hidden="true" width="100%" height="20">
            <rect width=${m.receivedPaise/peak*100+'%'} height="7" rx="3" fill="#00796c"/>
            <rect width=${m.spentPaise/peak*100+'%'} height="7" y="12" rx="3" fill="#526fa7"/>
          </svg></td>
          <td className="flowIn">${money(m.receivedPaise)}</td><td className="flowOut">${money(m.spentPaise)}</td>
          <td><b>${money(m.receivedPaise-m.spentPaise)}</b></td>
        </tr>`)}</tbody>
      </table></div>`}
  </section>`;
}
function SavingsGoal({balance,hidden,goal,load}){
  const [editing,edit]=useState(false),[busy,wait]=useState(false);
  const [label,name]=useState(''),[amount,change]=useState(''),[error,fail]=useState('');
  function start(){
    name(goal.label||'Emergency fund');change(goal.target?String(goal.target/100):'25000');
    fail('');edit(true);
  }
  const target=editing?Math.round(Number(amount)*100):goal?.target;
  const valid=target>=100&&target<=10000000000&&(!editing||target/100===Number(amount));
  const percent=valid?Math.min(100,Math.floor(Math.max(0,balance)*100/target)):0;
  async function save(remove){
    wait(true);fail('');
    try{
      if(remove){await api('/api/goal/remove',{});load({label:'',target:0})}
      else load(await api('/api/goal',{label:label.trim(),target},true));
      edit(false);
    }catch(e){fail(e.message)}finally{wait(false)}
  }
  return html`<section className="panel goal">
    <div className="between"><h3>${icon('star')} ${editing||!goal.target?'Savings goal':goal.label}</h3>
      ${!editing&&html`<button className="link" onClick=${start}>${goal.target?'Edit goal':'+ Set a goal'}</button>`}</div>
    ${editing&&html`<form onSubmit=${e=>{e.preventDefault();save(false)}}>
      <div className="goalFields">
        <${Field} label="What are you saving for?" value=${label} maxLength="48" onChange=${e=>name(e.target.value)}/>
        <${Field} label="Target (₹)" type="number" min="1" max="100000000" step="0.01" value=${amount} onChange=${e=>change(e.target.value)}/>
      </div>
      <div className="goalActions">
        <button disabled=${busy||!valid||!label.trim()}>Save goal</button>
        <button className="link" type="button" disabled=${busy} onClick=${()=>{edit(false);fail('')}}>Cancel</button>
        ${goal.target>0&&html`<button type="button" className="link" disabled=${busy} onClick=${()=>save(true)}>Remove goal</button>`}
      </div></form>`}
    ${error&&html`<p className="error" role="alert">${error}</p>`}
    ${valid&&!hidden&&html`<div aria-live="polite">
      <div className="between"><b>${percent===100?'Goal reached!':percent+'% saved'}</b>
        <span>${money(Math.max(0,target-balance))} to go · ${money(target)} target</span></div>
      <progress aria-label="Savings goal progress" value=${percent} max="100"></progress>
      <div className="between">${[0,25,50,75,100].map(m=>html`<small key=${m} className=${percent>=m?'positive':''}>${percent>=m?'✓ ':''}${m}%</small>`)}</div>
    </div>`}
    <small>${hidden&&valid?'Show your balance to see progress. ':''}Track your available balance against a target. No money is moved or locked.</small>
  </section>`;
}
function Dashboard() {
  const [compare,setCompare]=useState(false);
  const [unread,setUnread]=useState(0);
  const [account,load]=useState(null),[tab,select]=useState('Overview'),[page,setPage]=useState(0);
  const [activity,setActivity]=useState(null);
  const [filters,setFilters]=useState({});
  const [hidden,hide]=useState(false),[notice,notify]=useState(''),[error,fail]=useState('');
  useEffect(()=>{
    if(tab!=='Overview'&&tab!=='Activity')return;
    let active=true;
    const history=tab==='Activity';
    const request=history?api('/api/activity/search',{...filters,page},true):api('/api/overview');
    request.then(result=>{
      if(!active)return;
      if(history)setActivity(result);
      else {load(result);setUnread(result.unread)}
    }).catch(e=>{if(active)fail(e.message)});
    return ()=>{active=false};
  },[tab,page,filters]);
  function go(next){
    if(next===tab&&page===0)return;
    if(next!==tab)setFilters({});
    setActivity(null);select(next);setPage(0);notify('');fail('');
  }
  function changePage(next){setActivity(null);setPage(next);fail('')}
  if(!account)return html`<p className="loading">${error||'Loading account…'}</p>`;
  const {owner,balancePaise}=account;
  if(owner.admin)return html`<${Admin} owner=${owner}/>`;
  const rows=tab==='Activity'?(activity?.items||[]):account.entries;
  const entries=owner.teller?rows.map(e=>({...e,paise:-e.paise})):rows;
  const receivedPaise=owner.teller?account.spentPaise:account.receivedPaise;
  const spentPaise=owner.teller?account.receivedPaise:account.spentPaise;
  if(tab==='PIN'||tab==='PASSWORD')return html`<${Auth} initial=${tab} address=${owner.email}/>`;
  const overview=tab==='Overview',amount=value=>hidden?'••••••':money(value);
  const items=Object.entries(tabs).filter(([name])=>!owner.teller||!['Receive','Wallet','Deposits','Loans','Support'].includes(name))
    .map(([name,symbol])=>[name,symbol,owner.teller&&name==='Send money'?'Cash desk':name]);
  return html`<div className="workspace">
    <${Navigation} items=${items} current=${tab} go=${go}/>
    <main className="desk"><header><h2 tabIndex="-1">${owner.teller&&tab==='Send money'?'Cash desk':tab}</h2>
      <div className="profile">${!owner.teller&&html`<button className="link" onClick=${()=>go('Inbox')}>${icon('mail')} Inbox${unread?' ('+unread+')':''}</button>`}
      <button className="profile bare" aria-label=${'Security for '+owner.name} onClick=${()=>go('Security')}><span>${owner.name[0]}</span><b>${owner.name}</b></button></div></header>
    ${tab==='Inbox'&&html`<${Bills} amount=${amount}/><${Inbox} amount=${amount} setUnread=${setUnread}/>`}
    ${tab==='Support'&&html`<${Support}/>`}
    ${tab==='Receive'&&html`<${Receive} owner=${owner}/>`}
    ${error&&html`<p className="error">${error}</p>`}
    ${notice&&html`<p className="notice">${notice}</p>`}
    ${overview&&html`<div className="summary">
      <section className="balance"><div>${owner.teller?'Net cash received':'Available balance'} <button className="bare" aria-label="Toggle balance" onClick=${()=>hide(!hidden)}>${icon('eye')}</button></div>
        <h1>${amount(owner.teller?-balancePaise:balancePaise)}</h1><small>${owner.teller?'Drawer':'Savings'} •••• ${owner.account.slice(-4).toUpperCase()} · INR</small>
        <div><button onClick=${()=>go('Send money')}>${icon('send')} ${owner.teller?'Cash desk':'Send money'}</button>
        ${!owner.teller&&html`<button onClick=${()=>go('Receive')}>${icon('receive')} Receive</button>`}</div></section>
      <section className="panel totals"><h3>This month</h3>
        <div><span className="badge in">${icon('receive')}</span>Money in <strong>${amount(receivedPaise)}</strong></div>
        <div><span className="badge">${icon('send')}</span>Money out <strong>${amount(spentPaise)}</strong></div>
        ${!owner.teller?html`<button className="link" aria-expanded=${compare} aria-controls="cashflow"
          onClick=${()=>setCompare(v=>!v)}>${icon('activity')} ${compare?'Hide cash flow':'Compare 6 months'} ${icon('arrow')}</button>`:
          html`<button className="link" onClick=${()=>go('Assistant')}>${icon('star')} Ask Crest Assistant ${icon('arrow')}</button>`}
      </section></div>`}
    ${overview&&compare&&!owner.teller&&!hidden&&html`<${Budget}/>`}
    ${overview&&compare&&!owner.teller&&html`<${CashFlow} months=${account.cashFlow} hidden=${hidden}/>`}
    ${overview&&!owner.teller&&html`<${SavingsGoal} balance=${balancePaise} hidden=${hidden} goal=${account.goal}
      load=${goal=>load(current=>({...current,goal}))}/>`}
    ${tab==='Wallet'&&(owner.hasPin?html`<${Wallet} owner=${owner}/>`:html`<button onClick=${()=>go('PIN')}>Set your transfer PIN</button>`)}
    ${tab==='Deposits'&&html`<${DepositComparison}/>`}
    ${tab==='Deposits'&&(owner.hasPin?html`<${Deposits}/>`:html`<button onClick=${()=>go('PIN')}>Set your transfer PIN</button>`)}
    ${tab==='Loans'&&(owner.hasPin?html`<${Loans}/>`:html`<button onClick=${()=>go('PIN')}>Set your transfer PIN</button>`)}
    ${tab==='EMI calculator'&&html`<${Calculator}/>`}
    ${tab==='Activity'&&!owner.teller&&html`<${Statements}/>`}
    ${(overview||tab==='Activity')&&html`<section className="panel history"><div className="between"><h3>${overview?'Recent activity':'Transactions'}</h3>
      ${overview&&html`<button className="link" onClick=${()=>go('Activity')}>View all ${icon('arrow')}</button>`}</div>
      ${!overview&&html`<${ActivityFilters} apply=${next=>{setFilters(next);changePage(0)}}/>`}
      ${!overview&&!activity&&!error&&html`<p role="status">Loading transactions…</p>`}
      ${(overview||activity)&&!entries.length&&html`<p role="status">${overview?'No recent transactions.':'No matching transactions.'}</p>`}
      ${entries.slice(0,overview?5:20).map(entry=>html`<details key=${entry.id}>
        <summary><span className=${entry.paise>0?'badge in':'badge'}>${icon(entry.paise>0?'receive':'send')}</span>
        <div><b>${entry.party}</b><small>${entry.memo||'Transfer'}</small></div>
        <time>${new Date(entry.date).toLocaleDateString('en-IN',{month:'short',day:'numeric',year:'numeric',timeZone:'Asia/Kolkata'})}</time>
        <strong className=${entry.paise>0?'positive':''}>${entry.paise>0&&!hidden?'+':''}${amount(entry.paise)}</strong></summary>
        <p>${new Date(entry.date).toLocaleString('en-IN',{timeZone:'Asia/Kolkata'})} IST · Reference: ${entry.id}</p>
        ${!owner.teller&&!hidden&&html`<${Receipt} id=${entry.id}/>`}</details>`)}
      ${!overview&&html`<div className="between"><button className="link" disabled=${page===0} onClick=${()=>changePage(page-1)}>Newer</button>
      <small>Page ${page+1}</small>
      <button className="link" disabled=${!activity?.more} onClick=${()=>changePage(page+1)}>Older</button></div>`}</section>`}
    ${tab==='Security'&&html`<div className="depositGrid"><section className="panel narrow"><h3>${owner.name}</h3><p>${owner.email}</p>
      <p>Verify your email to change your sign-in details. After a reset, sign in again on all devices.</p>
      <button className="outline" onClick=${()=>go('PIN')}>${owner.hasPin?'Reset PIN':'Set PIN'}</button>
      <button className="outline" onClick=${()=>go('PASSWORD')}>Reset password</button>
      ${config.local&&html`<a className="link" href="/swagger-ui/index.html" target="_blank" rel="noopener">Local API documentation</a>`}</section>
      <${SecondFactor}/><${Sessions}/>${!owner.teller&&html`<${Verification}/>`}</div>`}
    ${tab==='Send money'&&(owner.hasPin?html`<${Send} teller=${owner.teller} close=${()=>go('Overview')} done=${id=>{go('Overview');notify('Transaction completed · '+id)}}/>`:html`<button onClick=${()=>go('PIN')}>Set your transfer PIN</button>`)}
    ${tab==='Assistant'&&html`<${Chat}/>`}
    </main></div>`;
}
const root=ReactDOM.createRoot(document.querySelector('#app'));
async function openSession(state){
  config=state?.token?state:await api('/api/csrf');
  if(config.pending||config.signedIn)history.replaceState(null,'','/');
  if(config.signedIn){
    activity();
    tabsChannel?.postMessage({tag:config.loginTag,login:true});
    root.render(html`<${React.Fragment}><${SessionGuard}/><${Dashboard}/></>`);
  }else root.render(config.pending?html`<${SecondFactor} login=${true}/>`:html`<${Auth}/>`);
}
openSession().catch(()=>root.render('Unable to connect. Refresh to try again.'));

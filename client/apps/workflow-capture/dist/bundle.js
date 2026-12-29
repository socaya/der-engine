/* @der-app {"appKey":"workflow-capture","displayName":"Workflow capture","module":"Data","version":"0.1.0-alpha.1","requiresDerApi":"1.0.0"} */
import{useCallback as be,useEffect as We,useMemo as P,useState as w}from"react";import{useAuth as Ve,useDevice as Ye,useOrgUnitBinding as Be,useOnlineStatus as Qe,useDerApi as He}from"@der/app-sdk";import{Fragment as te,jsx as e,jsxs as n}from"react/jsx-runtime";function ee(s){return s?s.replace(/^ROLE_/i,"").toLowerCase().replace(/_/g," ").replace(/\b\w/g,p=>p.toUpperCase()):"Any assigned role"}function ye(s){switch(s){case"DATA_SET":case"DATA_SET_SECTION":case"DATA_ELEMENT":return"Aggregate report";case"PROGRAM":case"PROGRAM_SECTION":case"PROGRAM_STAGE":case"PROGRAM_STAGE_SECTION":return"Patient / event program";case"TRACKED_ENTITY_TYPE":case"TRACKED_ENTITY_ATTRIBUTE":return"Tracked entity";default:return"Workflow"}}function ve(s){return s==="DATA_SET"||s==="DATA_SET_SECTION"||s==="DATA_ELEMENT"}function ke(s){switch(s){case"OPEN":return{label:"In progress",tone:"wc-tone--info"};case"AWAITING":return{label:"Awaiting next step",tone:"wc-tone--warn"};case"COMPLETED":return{label:"Completed \xB7 queued for DHIS2",tone:"wc-tone--ok"};case"REJECTED":return{label:"Rejected",tone:"wc-tone--danger"}}}function Je(s,p){switch(s){case"COMPLETE":return{label:"Completed",tone:"wc-tone--ok"};case"READY":return p?{label:"Ready \u2014 your turn",tone:"wc-tone--ok"}:{label:"Ready \u2014 another role",tone:"wc-tone--info"};case"IN_PROGRESS":return{label:"In progress",tone:"wc-tone--info"};case"BLOCKED":return{label:"Waiting on earlier step",tone:"wc-tone--warn"};default:return{label:"Pending",tone:"wc-tone--neutral"}}}function he(s){if(!s)return"\u2014";let p=new Date(s);return Number.isNaN(p.getTime())?s:p.toLocaleString(void 0,{month:"short",day:"numeric",hour:"2-digit",minute:"2-digit"})}function Ne(s){return s.categoryOptionComboDisplayName&&s.categoryOptionComboDisplayName!=="default"?`${s.dataElementDisplayName} \u2014 ${s.categoryOptionComboDisplayName}`:s.dataElementDisplayName||s.fieldRef}function ne(){let s=new Date,p=s.getFullYear(),u=String(s.getMonth()+1).padStart(2,"0");return`${p}${u}`}function Xe(s,p,u,v,o){let d=[];if(s)for(let k of s.sections)for(let b of k.fields)d.push(b);let l=v.split(":"),y=l[l.length-1]??"",$=/^\d{4}(?:\d{2}|Q[1-4]|W\d{1,2})?$/.test(y)?y:ne();if(!s||s.formType==="AGGREGATE"){let b={dataValues:d.filter(h=>h.requirement!=="READONLY").map(h=>{let N=(p[h.fieldRef]??"").trim();if(N==="")return null;let T={dataElement:h.dataElementUid,value:N};return h.categoryOptionComboUid&&(T.categoryOptionCombo=h.categoryOptionComboUid),u&&(T.orgUnit=u),$&&(T.period=$),T}).filter(h=>h!==null)};return o.trim()&&(b.note=o.trim()),JSON.stringify(b)}let g=d.filter(k=>k.requirement!=="READONLY").map(k=>{let b=(p[k.fieldRef]??"").trim();return b===""?null:{dataElement:k.dataElementUid,value:b}}).filter(k=>k!==null),_={events:[{programStage:s.bindingUid,orgUnit:u||void 0,occurredAt:new Date().toISOString().slice(0,10),dataValues:g}],dataValues:g};return o.trim()&&(_.note=o.trim()),JSON.stringify(_)}function Ze(){let s=Ve(),p=Ye(),u=Be(),v=Qe(),o=He(),[d,l]=w("tasks"),[y,$]=w([]),[g,z]=w(""),[_,k]=w([]),[b,h]=w([]),[N,T]=w("ALL"),[ae,xe]=w(!0),[K,m]=w({kind:"idle"}),[Re,se]=w(!1),[G,oe]=w(""),[j,re]=w(""),[Ee,_e]=w(!1),[i,q]=w(null),[Le,Ie]=w(!1),[f,V]=w(null),[Y,Ce]=w(null),[ie,Se]=w({}),[W,Ae]=w([]),[le,de]=w({}),[Ue,Me]=w({}),[Oe,Te]=w(""),[B,Q]=w(!1),[De,ce]=w(!1),[H,pe]=w(""),J=P(()=>{let t=new Map;for(let a of y)t.set(a.workflowId,a);return t},[y]),I=be(async()=>{xe(!0);try{let[t,a]=await Promise.all([o.listCaptureWorkflows(),typeof o.listWorkflowQueue=="function"?o.listWorkflowQueue({allDevices:!0}).catch(()=>({rows:[]})):Promise.resolve({rows:[]})]),r=t.workflows.filter(c=>c.enabled);$(r),k(a.rows??[]),r.length>0&&(z(c=>c||r[0].workflowId),oe(c=>c||r[0].workflowId)),(a.rows??[]).length===0&&r.length>0&&l(c=>c==="tasks"?"workflows":c)}catch(t){m({kind:"error",message:t instanceof Error?t.message:"Could not load workflows."})}finally{xe(!1)}},[o]);We(()=>{I()},[I]);let C=be(async t=>{if(!t){h([]);return}try{let a=await o.listCaptureRuns({workflowId:t});h(a.runs)}catch(a){m({kind:"error",message:a instanceof Error?a.message:"Could not load workflow cases."})}},[o]);We(()=>{g&&C(g)},[g,C]);let x=be(async t=>{q(t),Ie(!0),V(null),Ce(null),Se({}),Ae([]),de({}),Te(""),ce(!1),pe(""),m({kind:"idle"});try{let[a,r,c,L,U]=await Promise.all([o.getCaptureRun(t.runId).catch(()=>t),o.getCaptureRunForm(t.runId).catch(()=>null),o.getCaptureRunData(t.runId).catch(()=>({cells:{},lastUpdatedAt:null})),typeof o.getWorkflowRunReadiness=="function"?o.getWorkflowRunReadiness(t.runId).catch(()=>({readiness:{}})):Promise.resolve({readiness:{}}),typeof o.runValidation=="function"?o.runValidation(t.runId).catch(()=>({issues:[]})):Promise.resolve({issues:[]})]),ge=a,M=r,X=c;q(ge),V(M),Ce(X),Se(L.readiness??{}),Ae(U.issues??[]);let Pe={};for(let[F,D]of Object.entries(X?.cells??{}))Pe[F]=D??"";if(de(Pe),M&&typeof o.getOptionSet=="function"){let F=new Set;for(let D of M.sections)for(let O of D.fields)O.optionSetUid&&F.add(O.optionSetUid);if(F.size>0){let D={};await Promise.all(Array.from(F).map(async O=>{try{let qe=await o.getOptionSet(O);D[O]=(qe.options??[]).map(Z=>({code:Z.code,displayName:Z.displayName||Z.name||Z.code}))}catch{}})),Me(O=>({...O,...D}))}}}catch(a){m({kind:"error",message:a instanceof Error?a.message:"Could not open this workflow run."})}finally{Ie(!1)}},[o]),Fe=async t=>{t.preventDefault();let a=G||g;if(!(!a||!j.trim())){_e(!0),m({kind:"idle"});try{let r=await o.startCaptureRun(a,j.trim());re(""),se(!1),z(a),await Promise.all([I(),C(a)]),m({kind:"ok",message:`Started "${r.businessKey}".`}),await x(r)}catch(r){m({kind:"error",message:r instanceof Error?r.message:"Could not start workflow run."})}finally{_e(!1)}}},ue=i?J.get(i.workflowId)??null:null,R=P(()=>[...ue?.steps??[]].sort((a,r)=>a.ordinal-r.ordinal),[ue]),E=P(()=>{if(!i)return null;if(i.currentStepId){let t=R.find(a=>a.stepId===i.currentStepId);if(t)return t}return R.find(t=>ie[t.stepId]==="READY")??null},[i,R,ie]),$e=P(()=>{let t=new Map;for(let a of W)a.fieldRef&&t.set(a.fieldRef,a);return t},[W]),ze=async t=>{if(t.preventDefault(),!!i){if(f){let a=[];for(let r of f.sections)for(let c of r.fields)c.requirement==="REQUIRED"&&!(le[c.fieldRef]??"").trim()&&a.push(Ne(c));if(a.length>0){m({kind:"error",message:`Please complete required field${a.length===1?"":"s"}: ${a.slice(0,3).join(", ")}${a.length>3?"\u2026":""}.`});return}}Q(!0),m({kind:"idle"});try{let a=E?.stepId??i.currentStepId;if(a&&typeof o.contributeWorkflowStep=="function"){let r=Xe(f,le,u.orgUnitUid,i.businessKey,Oe),c=await o.contributeWorkflowStep(i.runId,a,r,p.deviceId);c.offlineQueued?m({kind:"ok",message:"Step saved to your offline queue \u2014 it will hand off automatically when the DER edge reconnects."}):c.completed?m({kind:"ok",message:"All workflow steps are complete. The compiled DHIS2 submission is saved on the edge and queued for central synchronisation."}):m({kind:"ok",message:`Step "${E?.displayName??"current step"}" submitted and handed off to the next role.`}),await Promise.all([I(),C(i.workflowId),x(i)])}else{let r=await o.advanceCaptureRun(i.runId);m({kind:"ok",message:r.completedByThisCall?"Workflow completed and queued for DHIS2 synchronisation.":"Workflow advanced to the next step."}),await Promise.all([I(),C(i.workflowId),x(i)])}}catch(a){m({kind:"error",message:a instanceof Error?a.message:"Could not submit this step."})}finally{Q(!1)}}},Ke=async()=>{if(!(!i||!H.trim()||typeof o.rejectWorkflowRun!="function")){Q(!0),m({kind:"idle"});try{await o.rejectWorkflowRun(i.runId,H.trim()),ce(!1),pe(""),m({kind:"ok",message:"Workflow run marked as rejected."}),await Promise.all([I(),C(i.workflowId),x(i)])}catch(t){m({kind:"error",message:t instanceof Error?t.message:"Could not reject run."})}finally{Q(!1)}}},S=J.get(g)??null,we=J.get(G||g)??null,fe=P(()=>N==="ALL"?b:N==="OPEN"?b.filter(t=>t.state==="OPEN"||t.state==="AWAITING"):b.filter(t=>t.state===N),[b,N]),Ge=P(()=>_.filter(t=>t.readiness==="READY").length,[_]),A=i?.state==="COMPLETED"||i?.state==="REJECTED",me=!!(i&&!A&&(!f||f.ownership.isMyStep)),je=(t,a)=>{if(!a)return"\u2014";let c=J.get(t)?.steps?.find(L=>L.stepId===a);return c?`${c.ordinal}. ${c.displayName}`:`${a.slice(0,8)}\u2026`};return n("div",{className:"wc-page",children:[e("style",{children:tt}),n("header",{className:"wc-header",children:[n("div",{className:"wc-header__text",children:[n("div",{className:"wc-header__title-row",children:[e("h1",{className:"wc-header__title",children:"Workflow capture"}),e("span",{className:`wc-tone ${v.isOnline?"wc-tone--ok":"wc-tone--warn"}`,title:v.isOnline?"Connected to DER edge":`Offline \u2014 ${v.queuedCount} queued`,children:v.isOnline?"Edge connected":`Offline \xB7 ${v.queuedCount} queued`})]}),e("p",{className:"wc-header__sub",children:"Collaborate across facility roles and devices on multi-step DHIS2 reports and patient cases. Completed steps save locally on the edge and sync to central DHIS2 once the workflow finishes."}),n("div",{className:"wc-meta-line",children:[n("span",{children:["Operator: ",e("strong",{children:s.displayName||s.username})]}),e("span",{children:"\xB7"}),n("span",{children:["Facility: ",e("strong",{children:u.bound?u.orgUnitDisplayName||u.orgUnitUid:"Not bound"})]}),p.deviceId&&n(te,{children:[e("span",{children:"\xB7"}),n("span",{children:["Device: ",n("code",{className:"wc-mono",children:[p.deviceId.slice(0,8),"\u2026"]})]})]})]})]}),n("div",{className:"wc-header__actions",children:[!i&&n(te,{children:[e("button",{type:"button",className:"wc-btn wc-btn--secondary",onClick:()=>{I(),g&&C(g)},disabled:ae,children:ae?"Refreshing\u2026":"Refresh"}),e("button",{type:"button",className:"wc-btn wc-btn--primary",disabled:!u.bound||y.length===0,onClick:()=>{oe(g||y[0]?.workflowId||""),se(t=>!t)},children:Re?"Close form":"Start new workflow"})]}),i&&e("button",{type:"button",className:"wc-btn wc-btn--secondary",onClick:()=>{q(null),V(null),m({kind:"idle"})},children:"\u2190 Back to workflows"})]})]}),!u.bound&&e("p",{className:"wc-inline-alert wc-inline-alert--danger",children:"This device is not bound to a facility (organisation unit) yet. Ask an administrator to finish provisioning before starting or submitting workflow runs."}),K.kind==="ok"&&e("p",{className:"wc-inline-alert wc-inline-alert--ok","data-test":"wc-ok",children:K.message}),K.kind==="error"&&e("p",{className:"wc-inline-alert wc-inline-alert--danger","data-test":"wc-err",children:K.message}),Re&&!i&&n("section",{className:"wc-panel","data-test":"wc-start-panel",children:[e("div",{className:"wc-panel__head",children:n("div",{children:[e("h2",{className:"wc-panel__title",children:"Start a new workflow run"}),e("p",{className:"wc-panel__subtitle",children:"Choose the workflow and give this case or reporting period a clear reference."})]})}),n("form",{onSubmit:Fe,className:"wc-form-grid",children:[n("label",{className:"wc-field",children:[e("span",{className:"wc-field__label",children:"Workflow"}),e("select",{className:"wc-input",value:G,onChange:t=>oe(t.target.value),children:y.map(t=>n("option",{value:t.workflowId,children:[t.displayName," (",ye(t.boundMetadataKind)," \xB7 ",t.steps?.length??0," step",(t.steps?.length??0)===1?"":"s",")"]},t.workflowId))})]}),n("label",{className:"wc-field",children:[e("span",{className:"wc-field__label",children:ve(we?.boundMetadataKind)?"Reporting period / facility reference":"Case or patient reference"}),n("div",{style:{display:"flex",gap:8},children:[e("input",{className:"wc-input",value:j,onChange:t=>re(t.target.value),placeholder:ve(we?.boundMetadataKind)?`e.g. ${u.orgUnitUid||"facility"}:${ne()}`:"e.g. ANC-2026-0042 or patient ID"}),ve(we?.boundMetadataKind)&&n("button",{type:"button",className:"wc-btn wc-btn--secondary",style:{whiteSpace:"nowrap"},onClick:()=>{let t=u.orgUnitUid?`${u.orgUnitUid}:`:"";re(`${t}${ne()}`)},children:["Use ",ne()]})]}),e("span",{className:"wc-field__hint",children:"Uniquely identifies this report or patient case across all team members."})]}),n("div",{className:"wc-form-actions",children:[e("button",{type:"submit",className:"wc-btn wc-btn--primary",disabled:!G||!j.trim()||Ee,children:Ee?"Starting\u2026":"Start & open first step"}),e("button",{type:"button",className:"wc-btn wc-btn--secondary",onClick:()=>se(!1),children:"Cancel"})]})]})]}),!ae&&y.length===0&&!i&&n("section",{className:"wc-panel",children:[e("div",{className:"wc-panel__head",children:n("div",{children:[e("h2",{className:"wc-panel__title",children:"No active workflows yet"}),e("p",{className:"wc-panel__subtitle",children:"Distributed workflows are configured by a facility administrator in the DER Admin Console."})]})}),e("p",{style:{margin:0,fontSize:14.5,color:"var(--der-ink-600)",maxWidth:720},children:"Once an administrator creates and enables a workflow (for example, assigning triage capture to a clerk, clinical observations to a clinician, and sign-off to a data manager), it will appear here automatically so your team can start cases and complete assigned steps online or offline."})]}),!i&&y.length>0&&n(te,{children:[n("div",{className:"wc-toolbar","data-test":"der-wc-toolbar",children:[n("div",{className:"wc-seg-group",role:"tablist","aria-label":"Workflow view",children:[n("button",{type:"button",role:"tab","aria-selected":d==="tasks",className:`wc-seg-btn${d==="tasks"?" wc-seg-btn--active":""}`,onClick:()=>l("tasks"),children:["My pending tasks (",Ge,")"]}),n("button",{type:"button",role:"tab","aria-selected":d==="workflows",className:`wc-seg-btn${d==="workflows"?" wc-seg-btn--active":""}`,onClick:()=>l("workflows"),children:["All workflows (",y.length,")"]})]}),d==="workflows"&&n("div",{style:{display:"flex",alignItems:"center",gap:12,flexWrap:"wrap"},children:[e("select",{"aria-label":"Select workflow",className:"wc-input wc-input--compact",value:g,onChange:t=>z(t.target.value),children:y.map(t=>e("option",{value:t.workflowId,children:t.displayName},t.workflowId))}),e("div",{className:"wc-seg-group",role:"group","aria-label":"Filter runs by status",children:["ALL","OPEN","COMPLETED","REJECTED"].map(t=>e("button",{type:"button",className:`wc-seg-btn${N===t?" wc-seg-btn--active":""}`,onClick:()=>T(t),children:t==="ALL"?"All":t==="OPEN"?"In progress":t==="COMPLETED"?"Completed":"Rejected"},t))})]})]}),d==="tasks"?n("section",{className:"wc-panel",children:[e("div",{className:"wc-panel__head",children:n("div",{children:[e("h2",{className:"wc-panel__title",children:"Steps assigned to your role"}),e("p",{className:"wc-panel__subtitle",children:"Tasks across all enabled workflows that need your input now or are waiting on an earlier step."})]})}),_.length===0?n("p",{style:{margin:0,fontSize:14.5,color:"var(--der-ink-500)"},children:["You have no pending workflow steps right now. Switch to"," ",e("button",{type:"button",className:"wc-link-btn",onClick:()=>l("workflows"),children:"All workflows"})," ","or start a new workflow above."]}):e("div",{className:"wc-table-wrap",children:n("table",{className:"wc-table",children:[e("thead",{children:n("tr",{children:[e("th",{children:"Case / reference"}),e("th",{children:"Workflow"}),e("th",{children:"Step"}),e("th",{children:"Role"}),e("th",{children:"Status"}),e("th",{children:"Updated"}),e("th",{children:"Action"})]})}),e("tbody",{children:_.map(t=>{let a=t.readiness==="READY";return n("tr",{children:[e("td",{children:e("button",{type:"button",className:"wc-link-btn wc-link-btn--strong",onClick:()=>{x({runId:t.runId,workflowId:t.workflowId,businessKey:t.businessKey,currentStepId:t.stepId,state:"OPEN",updatedAt:t.runUpdatedAt})},children:t.businessKey})}),e("td",{children:t.workflowName}),n("td",{children:[t.stepOrdinal,". ",t.stepName]}),e("td",{children:ee(t.ownerRole)}),n("td",{children:[e("span",{className:`wc-tone ${a?"wc-tone--ok":"wc-tone--warn"}`,children:a?"Ready for you":"Waiting on prior step"}),t.validationErrorCount>0&&n("span",{className:"wc-tone wc-tone--danger",style:{marginLeft:10},children:[t.validationErrorCount," issue",t.validationErrorCount===1?"":"s"]})]}),e("td",{className:"wc-muted",children:he(t.runUpdatedAt)}),e("td",{children:e("button",{type:"button",className:"wc-link-btn",onClick:()=>{x({runId:t.runId,workflowId:t.workflowId,businessKey:t.businessKey,currentStepId:t.stepId,state:"OPEN",updatedAt:t.runUpdatedAt})},children:a?"Continue \u2192":"View \u2192"})})]},`${t.runId}:${t.stepId}`)})})]})})]}):n(te,{children:[S&&n("section",{className:"wc-panel",children:[e("div",{className:"wc-panel__head",children:n("div",{children:[e("h2",{className:"wc-panel__title",children:S.displayName}),n("p",{className:"wc-panel__subtitle",children:[ye(S.boundMetadataKind)," \xB7 Version ",S.version,S.requiresApproval?" \xB7 Requires approval before sync":""]})]})}),(S.steps?.length??0)>0&&e("ol",{className:"wc-pipeline",children:[...S.steps??[]].sort((t,a)=>t.ordinal-a.ordinal).map(t=>n("li",{className:"wc-pipeline__step",children:[n("span",{className:"wc-pipeline__num",children:[t.ordinal,"."]}),e("span",{className:"wc-pipeline__name",children:t.displayName}),e("span",{className:"wc-pipeline__role",children:ee(t.ownerRole)})]},t.stepId))})]}),n("section",{className:"wc-panel",children:[e("div",{className:"wc-panel__head",children:n("div",{children:[n("h2",{className:"wc-panel__title",children:["Cases & reports (",fe.length,")"]}),e("p",{className:"wc-panel__subtitle",children:"Open any case to inspect earlier contributions, complete your assigned step, or track synchronisation."})]})}),fe.length===0?e("p",{style:{margin:0,fontSize:14.5,color:"var(--der-ink-500)"},children:b.length===0?'No runs have been started for this workflow yet. Click "Start new workflow" to create the first one.':"No runs match the selected status filter."}):e("div",{className:"wc-table-wrap",children:n("table",{className:"wc-table",children:[e("thead",{children:n("tr",{children:[e("th",{children:"Case / reference"}),e("th",{children:"Current step"}),e("th",{children:"Status"}),e("th",{children:"Last updated"}),e("th",{children:"Action"})]})}),e("tbody",{children:fe.map(t=>{let a=ke(t.state);return n("tr",{children:[e("td",{children:e("button",{type:"button",className:"wc-link-btn wc-link-btn--strong",onClick:()=>{x(t)},children:t.businessKey})}),e("td",{children:t.state==="COMPLETED"?"All steps finished":je(t.workflowId,t.currentStepId)}),e("td",{children:e("span",{className:`wc-tone ${a.tone}`,children:a.label})}),e("td",{className:"wc-muted",children:he(t.updatedAt)}),e("td",{children:e("button",{type:"button",className:"wc-link-btn",onClick:()=>{x(t)},children:"Open \u2192"})})]},t.runId)})})]})})]})]})]}),i&&n("div",{className:"wc-workspace","data-test":"wc-run-card",children:[e("div",{className:"wc-workspace__head",children:n("div",{children:[n("div",{className:"wc-breadcrumb",children:[e("button",{type:"button",className:"wc-link-btn",onClick:()=>{q(null),V(null),m({kind:"idle"})},children:"Workflow capture"}),e("span",{children:"/"}),e("span",{children:ue?.displayName??"Workflow"})]}),e("h2",{className:"wc-workspace__title",children:i.businessKey}),n("div",{className:"wc-meta-line",children:[e("span",{className:`wc-tone ${ke(i.state).tone}`,children:ke(i.state).label}),e("span",{children:"\xB7"}),n("span",{children:["Updated ",he(i.updatedAt)]}),e("span",{children:"\xB7"}),n("span",{children:["Run ID ",n("code",{className:"wc-mono",children:[i.runId.slice(0,8),"\u2026"]})]})]})]})}),R.length>0&&n("section",{className:"wc-panel",children:[e("div",{className:"wc-panel__head",children:n("div",{children:[e("h3",{className:"wc-panel__title",children:"Workflow steps"}),e("p",{className:"wc-panel__subtitle",children:"Progress across each role in this distributed workflow."})]})}),e("div",{className:"wc-table-wrap",children:n("table",{className:"wc-table",children:[e("thead",{children:n("tr",{children:[e("th",{children:"Step"}),e("th",{children:"Assigned role"}),e("th",{children:"Status"})]})}),e("tbody",{children:R.map(t=>{let a=t.stepId===(E?.stepId??i.currentStepId),r=a&&(!f||f.ownership.isMyStep),c=i.state==="COMPLETED"?{label:"Completed",tone:"wc-tone--ok"}:Je(ie[t.stepId],r);return n("tr",{children:[n("td",{children:[n("strong",{style:{fontWeight:a?700:500},children:[t.ordinal,". ",t.displayName]}),a&&!A&&e("span",{className:"wc-muted",style:{marginLeft:8},children:"(active)"})]}),e("td",{children:ee(t.ownerRole)}),e("td",{children:e("span",{className:`wc-tone ${c.tone}`,children:c.label})})]},t.stepId)})})]})})]}),Le?e("p",{className:"wc-muted",children:"Loading workflow form and previous contributions\u2026"}):n("div",{className:"wc-grid-2",children:[n("section",{className:"wc-panel",children:[e("div",{className:"wc-panel__head",children:n("div",{children:[e("h3",{className:"wc-panel__title",children:A?"Recorded values":E?`Step ${E.ordinal}: ${E.displayName}`:f?.displayName||"Current step"}),e("p",{className:"wc-panel__subtitle",children:f?`${f.displayName} \xB7 ${ye(f.bindingKind)}`:"Complete this step to hand off to the next role."})]})}),f&&!f.ownership.isMyStep&&!A&&e("p",{className:"wc-inline-alert wc-inline-alert--warn",children:f.ownership.blockingReason==="DEVICE_REVOKED"?"This step is assigned to a revoked device and needs an administrator to reassign it before entries can be edited.":`Read-only \u2014 this step belongs to ${ee(f.ownership.ownerRole)}${f.ownership.ownerDeviceId?` on device ${f.ownership.ownerDeviceId.slice(0,8)}\u2026`:""}.`}),W.length>0&&n("div",{className:"wc-issues","data-test":"wc-validation-issues",children:[n("div",{className:"wc-issues__title",children:["Validation checks (",W.length,")"]}),e("ul",{className:"wc-issues__list",children:W.map(t=>n("li",{className:t.severity==="ERROR"?"wc-tone--danger":"wc-tone--warn",children:[n("strong",{children:[t.severity==="ERROR"?"Error":"Notice",":"]})," ",t.message]},t.issueId))})]}),n("form",{onSubmit:ze,className:"wc-form-grid",children:[f&&f.sections.length>0?f.sections.map((t,a)=>n("div",{className:"wc-section-block",children:[t.displayName&&e("h4",{className:"wc-section-title",children:t.displayName}),e("div",{className:"wc-fields-stack",children:t.fields.map(r=>{let c=le[r.fieldRef]??"",L=!me||r.requirement==="READONLY",U=$e.get(r.fieldRef),ge=r.optionSetUid?Ue[r.optionSetUid]:void 0;return n("label",{className:"wc-field",children:[n("span",{className:"wc-field__label",children:[Ne(r),r.requirement==="REQUIRED"&&e("span",{className:"wc-tone--danger","aria-hidden":"true",children:" *"}),r.requirement==="READONLY"&&e("span",{className:"wc-muted",children:" (read-only)"})]}),et(r,c,L,ge,M=>de(X=>({...X,[r.fieldRef]:M}))),U&&e("span",{className:`wc-field__hint ${U.severity==="ERROR"?"wc-tone--danger":"wc-tone--warn"}`,children:U.message})]},r.fieldRef)})})]},t.sectionUid??`sec-${a}`)):!A&&n("label",{className:"wc-field",children:[e("span",{className:"wc-field__label",children:"Step sign-off / review note (optional)"}),e("textarea",{className:"wc-input wc-textarea",rows:3,disabled:!me,value:Oe,onChange:t=>Te(t.target.value),placeholder:"Add any clinical review or handoff remarks for the next role\u2026"}),e("span",{className:"wc-field__hint",children:"This step has no extra data-entry fields \u2014 review the prior contributions and submit to hand off."})]}),!A&&n("div",{className:"wc-form-actions",children:[e("button",{type:"submit",className:"wc-btn wc-btn--primary",disabled:!me||B,children:B?"Submitting\u2026":R.length>0&&E&&E.ordinal===R[R.length-1].ordinal?"Complete workflow & queue for DHIS2":"Submit step & hand off"}),typeof o.rejectWorkflowRun=="function"&&e("button",{type:"button",className:"wc-btn wc-btn--ghost-danger",disabled:B,onClick:()=>ce(t=>!t),children:De?"Cancel rejection":"Reject case\u2026"})]})]}),De&&!A&&n("div",{className:"wc-reject-box",children:[n("label",{className:"wc-field",children:[e("span",{className:"wc-field__label",children:"Reason for rejecting this workflow run"}),e("input",{className:"wc-input",value:H,onChange:t=>pe(t.target.value),placeholder:"Explain why this submission is rejected\u2026"})]}),e("div",{className:"wc-form-actions",children:e("button",{type:"button",className:"wc-btn wc-btn--danger",disabled:!H.trim()||B,onClick:()=>{Ke()},children:"Confirm rejection"})})]})]}),n("section",{className:"wc-panel",children:[e("div",{className:"wc-panel__head",children:n("div",{children:[e("h3",{className:"wc-panel__title",children:"Previous contributions"}),e("p",{className:"wc-panel__subtitle",children:"Values already captured by earlier steps in this workflow (read-only)."})]})}),f&&f.upstreamContext.length>0?e("div",{style:{display:"flex",flexDirection:"column",gap:18},children:f.upstreamContext.map(t=>n("div",{children:[e("h4",{className:"wc-section-title",children:t.stepDisplayName}),e("dl",{className:"wc-kv-list",children:t.fields.map(a=>n("div",{className:"wc-kv-row",children:[e("dt",{children:Ne(a)}),e("dd",{children:Y?.cells[a.fieldRef]||"\u2014"})]},a.fieldRef))})]},t.stepId))}):Y&&Object.keys(Y.cells).length>0?e("dl",{className:"wc-kv-list",children:Object.entries(Y.cells).map(([t,a])=>n("div",{className:"wc-kv-row",children:[e("dt",{children:e("code",{className:"wc-mono",children:t})}),e("dd",{children:a||"\u2014"})]},t))}):e("p",{className:"wc-muted",style:{margin:0,fontSize:14},children:"No values have been recorded by earlier steps yet."}),n("p",{className:"wc-note",children:[e("strong",{children:"Offline-first handoff."})," Completing a step writes to the local DER edge immediately (or your offline queue if disconnected). Once all steps finish, DER compiles the DHIS2 submission and syncs it automatically."]})]})]})]})]})}function et(s,p,u,v,o){let d=s.valueType;return v&&v.length>0?n("select",{className:"wc-input",value:p,disabled:u,onChange:l=>o(l.target.value),children:[e("option",{value:"",children:"\u2014 Select \u2014"}),v.map(l=>e("option",{value:l.code,children:l.displayName},l.code))]}):d==="BOOLEAN"||d==="TRUE_ONLY"?n("span",{className:"wc-checkbox-row",children:[e("input",{type:"checkbox",checked:p==="true",disabled:u,onChange:l=>o(l.target.checked?"true":d==="TRUE_ONLY"?"":"false")}),e("span",{children:p==="true"?"Yes":"No"})]}):d==="LONG_TEXT"?e("textarea",{className:"wc-input wc-textarea",rows:3,value:p,disabled:u,onChange:l=>o(l.target.value)}):d==="NUMBER"||d==="INTEGER"||d==="INTEGER_POSITIVE"||d==="INTEGER_NEGATIVE"||d==="INTEGER_ZERO_OR_POSITIVE"||d==="PERCENTAGE"||d==="UNIT_INTERVAL"?e("input",{type:"number",className:"wc-input",value:p,disabled:u,step:d.startsWith("INTEGER")?"1":"any",onChange:l=>o(l.target.value)}):d==="DATE"?e("input",{type:"date",className:"wc-input",value:p,disabled:u,onChange:l=>o(l.target.value)}):d==="DATETIME"?e("input",{type:"datetime-local",className:"wc-input",value:p,disabled:u,onChange:l=>o(l.target.value)}):d==="TIME"?e("input",{type:"time",className:"wc-input",value:p,disabled:u,onChange:l=>o(l.target.value)}):e("input",{type:"text",className:"wc-input",value:p,disabled:u,onChange:l=>o(l.target.value)})}var tt=`
.wc-page {
  display: flex;
  flex-direction: column;
  gap: 26px;
  width: 100%;
  max-width: none;
  margin: 0;
  padding: 18px 28px 44px;
  background: transparent;
  color: var(--der-ink-800, #1f2f46);
  line-height: 1.6;
  box-sizing: border-box;
}

.wc-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 20px;
  flex-wrap: wrap;
  padding-bottom: 16px;
  border-bottom: 1px solid var(--der-border-subtle, #e3e8ef);
}

.wc-header__text {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}

.wc-header__title-row {
  display: flex;
  align-items: baseline;
  gap: 14px;
  flex-wrap: wrap;
}

.wc-header__title {
  margin: 0;
  font-size: 28px;
  line-height: 1.18;
  font-weight: 700;
  color: var(--der-ink-900, #0f1c2e);
  letter-spacing: -0.02em;
}

.wc-header__sub {
  margin: 0;
  font-size: 15px;
  color: var(--der-ink-600, #475569);
  max-width: 780px;
}

.wc-meta-line {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 13px;
  color: var(--der-ink-500, #64748b);
}

.wc-header__actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.wc-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  flex-wrap: wrap;
}

.wc-seg-group {
  display: inline-flex;
  border: 1px solid var(--der-border-subtle, #dce3ec);
  border-radius: 4px;
  overflow: hidden;
  background: transparent;
}

.wc-seg-btn {
  appearance: none;
  border: none;
  background: transparent;
  padding: 7px 14px;
  font-size: 13px;
  font-weight: 500;
  color: var(--der-ink-600, #475569);
  cursor: pointer;
  border-right: 1px solid var(--der-border-subtle, #dce3ec);
}

.wc-seg-btn:last-child { border-right: none; }

.wc-seg-btn--active {
  background: rgba(17, 29, 46, 0.07);
  color: var(--der-ink-900, #0f1c2e);
  font-weight: 600;
}

.wc-seg-btn:not(.wc-seg-btn--active):hover {
  background: rgba(17, 29, 46, 0.035);
  color: var(--der-ink-900, #0f1c2e);
}

.wc-panel {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 0;
  background: transparent;
  border: none;
}

.wc-panel__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--der-border-subtle, #e3e8ef);
}

.wc-panel__title {
  margin: 0;
  font-size: 18px;
  font-weight: 700;
  color: var(--der-ink-900, #0f1c2e);
  letter-spacing: -0.01em;
}

.wc-panel__subtitle {
  margin: 3px 0 0;
  font-size: 13.5px;
  color: var(--der-ink-500, #64748b);
}

.wc-pipeline {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-wrap: wrap;
  gap: 10px 24px;
}

.wc-pipeline__step {
  display: inline-flex;
  align-items: baseline;
  gap: 6px;
  font-size: 14px;
}

.wc-pipeline__num {
  font-weight: 700;
  color: var(--der-ink-500, #64748b);
}

.wc-pipeline__name {
  font-weight: 600;
  color: var(--der-ink-900, #0f1c2e);
}

.wc-pipeline__role {
  font-size: 13px;
  color: var(--der-ink-500, #64748b);
}

.wc-table-wrap {
  width: 100%;
  overflow-x: auto;
}

.wc-table {
  width: 100%;
  border-collapse: collapse;
  background: transparent;
}

.wc-table thead th {
  text-align: left;
  font-size: 12px;
  font-weight: 600;
  text-transform: uppercase;
  letter-spacing: 0.04em;
  color: var(--der-ink-500, #64748b);
  padding: 9px 14px 9px 0;
  border-bottom: 1px solid var(--der-border-subtle, #e3e8ef);
  white-space: nowrap;
}

.wc-table tbody td {
  padding: 11px 16px 11px 0;
  font-size: 14px;
  color: var(--der-ink-800, #1f2f46);
  border-bottom: 1px solid var(--der-border-subtle, #e3e8ef);
  white-space: nowrap;
  vertical-align: middle;
}

.wc-table tbody tr:hover td {
  background: rgba(17, 29, 46, 0.025);
}

.wc-tone {
  font-size: 13.5px;
  font-weight: 600;
}
.wc-tone--ok { color: var(--der-success-ink, #166534); }
.wc-tone--warn { color: var(--der-warning-ink, #9a5b13); }
.wc-tone--danger { color: var(--der-danger-ink, #b91c1c); }
.wc-tone--info { color: var(--der-ink-700, #334155); }
.wc-tone--neutral { color: var(--der-ink-500, #64748b); }

.wc-muted { color: var(--der-ink-500, #64748b); }

.wc-mono {
  font-family: var(--der-font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 13px;
}

.wc-inline-alert {
  margin: 0;
  padding: 10px 0;
  border-top: 1px solid var(--der-border-subtle, #e3e8ef);
  border-bottom: 1px solid var(--der-border-subtle, #e3e8ef);
  font-size: 14px;
  font-weight: 500;
}
.wc-inline-alert--ok { color: var(--der-success-ink, #166534); }
.wc-inline-alert--warn { color: var(--der-warning-ink, #9a5b13); }
.wc-inline-alert--danger { color: var(--der-danger-ink, #b91c1c); }

.wc-btn {
  appearance: none;
  padding: 8px 16px;
  min-height: 36px;
  border-radius: 4px;
  font-size: 13.5px;
  font-weight: 500;
  font-family: inherit;
  cursor: pointer;
  transition: background 120ms ease, border-color 120ms ease;
}
.wc-btn:disabled { opacity: 0.55; cursor: not-allowed; }
.wc-btn--primary {
  background: var(--der-primary, #147cd7);
  border: 1px solid var(--der-primary-700, #1063ad);
  color: #ffffff;
}
.wc-btn--secondary {
  background: transparent;
  border: 1px solid var(--der-border, #cbd5e1);
  color: var(--der-ink-900, #0f1c2e);
}
.wc-btn--secondary:hover:not(:disabled) { background: rgba(17, 29, 46, 0.04); }
.wc-btn--danger {
  background: var(--der-danger-ink, #b91c1c);
  border: 1px solid var(--der-danger-ink, #b91c1c);
  color: #ffffff;
}
.wc-btn--ghost-danger {
  background: transparent;
  border: 1px solid var(--der-border-subtle, #dce3ec);
  color: var(--der-danger-ink, #b91c1c);
}

.wc-link-btn {
  appearance: none;
  background: none;
  border: none;
  padding: 0;
  font: inherit;
  font-size: 13.5px;
  font-weight: 500;
  color: var(--der-brand-500, #147cd7);
  cursor: pointer;
}
.wc-link-btn:hover { text-decoration: underline; }
.wc-link-btn--strong {
  color: var(--der-ink-900, #0f1c2e);
  font-weight: 600;
}

.wc-workspace {
  display: flex;
  flex-direction: column;
  gap: 24px;
}

.wc-breadcrumb {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--der-ink-500, #64748b);
  margin-bottom: 4px;
}

.wc-workspace__title {
  margin: 0 0 6px;
  font-size: 22px;
  font-weight: 700;
  color: var(--der-ink-900, #0f1c2e);
}

.wc-grid-2 {
  display: grid;
  grid-template-columns: minmax(0, 1.45fr) minmax(0, 1fr);
  column-gap: 44px;
  row-gap: 28px;
  align-items: start;
}

.wc-form-grid {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.wc-section-block {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.wc-section-title {
  margin: 0;
  font-size: 13px;
  font-weight: 700;
  text-transform: uppercase;
  letter-spacing: 0.04em;
  color: var(--der-ink-500, #64748b);
}

.wc-fields-stack {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.wc-field {
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.wc-field__label {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--der-ink-800, #1f2f46);
}

.wc-field__hint {
  font-size: 12.5px;
  color: var(--der-ink-500, #64748b);
}

.wc-input {
  width: 100%;
  box-sizing: border-box;
  min-height: 38px;
  padding: 7px 11px;
  border: 1px solid var(--der-border-subtle, #cbd5e1);
  border-radius: 4px;
  background: rgba(255, 255, 255, 0.78);
  color: var(--der-ink-900, #0f1c2e);
  font-size: 14px;
  font-family: inherit;
}

.wc-input:focus {
  outline: none;
  background: #ffffff;
  border-color: var(--der-border-strong, #64748b);
}

.wc-input:disabled {
  background: transparent;
  color: var(--der-ink-600, #475569);
}

.wc-input--compact {
  width: auto;
  min-width: 220px;
  min-height: 34px;
  padding: 5px 10px;
}

.wc-textarea {
  resize: vertical;
  min-height: 76px;
}

.wc-checkbox-row {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 14px;
}

.wc-form-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  padding-top: 6px;
}

.wc-reject-box {
  padding-top: 14px;
  border-top: 1px solid var(--der-border-subtle, #e3e8ef);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.wc-issues {
  padding: 10px 0;
  border-bottom: 1px solid var(--der-border-subtle, #e3e8ef);
}

.wc-issues__title {
  font-size: 13px;
  font-weight: 700;
  color: var(--der-ink-800, #1f2f46);
  margin-bottom: 6px;
}

.wc-issues__list {
  margin: 0;
  padding-left: 18px;
  font-size: 13.5px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.wc-kv-list {
  display: flex;
  flex-direction: column;
  margin: 8px 0 0;
}

.wc-kv-row {
  display: grid;
  grid-template-columns: minmax(130px, 180px) minmax(0, 1fr);
  gap: 14px;
  padding: 9px 0;
  border-bottom: 1px solid var(--der-border-subtle, #e3e8ef);
}
.wc-kv-row:last-child { border-bottom: none; }
.wc-kv-row dt { font-size: 13.5px; color: var(--der-ink-500, #64748b); }
.wc-kv-row dd { margin: 0; font-size: 14px; color: var(--der-ink-900, #0f1c2e); word-break: break-word; }

.wc-note {
  margin: 10px 0 0;
  padding-top: 14px;
  border-top: 1px solid var(--der-border-subtle, #e3e8ef);
  font-size: 13.5px;
  color: var(--der-ink-500, #64748b);
}
.wc-note strong { color: var(--der-ink-700, #334155); }

@media (max-width: 1024px) {
  .wc-grid-2 { grid-template-columns: 1fr; }
}

@media (max-width: 768px) {
  .wc-page { padding: 12px 14px 32px; }
  .wc-kv-row { grid-template-columns: 1fr; gap: 2px; }
}
`;export{Ze as default};

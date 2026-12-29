/* @der-app {"appKey":"workflow-capture","displayName":"Workflow capture","module":"Data","version":"0.1.0-alpha.1","requiresDerApi":"1.0.0"} */
import{useCallback as we,useEffect as Pe,useMemo as P,useState as u}from"react";import{useAuth as qe,useDevice as Ye,useOrgUnitBinding as Be,useOnlineStatus as Qe,useDerApi as Je}from"@der/app-sdk";import{Fragment as ke,jsx as t,jsxs as n}from"react/jsx-runtime";function fe(r){return r?r.replace(/^ROLE_/i,"").toLowerCase().replace(/_/g," ").replace(/\b\w/g,p=>p.toUpperCase()):"Any assigned role"}function He(r){switch(r){case"DATA_SET":case"DATA_SET_SECTION":case"DATA_ELEMENT":return"Aggregate report";case"PROGRAM":case"PROGRAM_SECTION":case"PROGRAM_STAGE":case"PROGRAM_STAGE_SECTION":return"Patient / event program";case"TRACKED_ENTITY_TYPE":case"TRACKED_ENTITY_ATTRIBUTE":return"Tracked entity";default:return"Workflow"}}function me(r){return r==="DATA_SET"||r==="DATA_SET_SECTION"||r==="DATA_ELEMENT"}function ge(r){switch(r){case"OPEN":return{label:"In progress",tone:"wc-tone--info"};case"AWAITING":return{label:"Awaiting next step",tone:"wc-tone--warn"};case"COMPLETED":return{label:"Completed \xB7 queued for DHIS2",tone:"wc-tone--ok"};case"REJECTED":return{label:"Rejected",tone:"wc-tone--danger"}}}function Xe(r,p){switch(r){case"COMPLETE":return{label:"Completed",tone:"wc-tone--ok"};case"READY":return p?{label:"Ready \u2014 your turn",tone:"wc-tone--ok"}:{label:"Ready \u2014 another role",tone:"wc-tone--info"};case"IN_PROGRESS":return{label:"In progress",tone:"wc-tone--info"};case"BLOCKED":return{label:"Waiting on earlier step",tone:"wc-tone--warn"};default:return{label:"Pending",tone:"wc-tone--neutral"}}}function be(r){if(!r)return"\u2014";let p=new Date(r);return Number.isNaN(p.getTime())?r:p.toLocaleString(void 0,{month:"short",day:"numeric",hour:"2-digit",minute:"2-digit"})}function ye(r){return r.categoryOptionComboDisplayName&&r.categoryOptionComboDisplayName!=="default"?`${r.dataElementDisplayName} \u2014 ${r.categoryOptionComboDisplayName}`:r.dataElementDisplayName||r.fieldRef}function X(){let r=new Date,p=r.getFullYear(),w=String(r.getMonth()+1).padStart(2,"0");return`${p}${w}`}function Ze(r,p,w,v,o){let l=[];if(r)for(let g of r.sections)for(let k of g.fields)l.push(k);let d=v.split(":"),h=d[d.length-1]??"",C=/^\d{4}(?:\d{2}|Q[1-4]|W\d{1,2})?$/.test(h)?h:X();if(!r||r.formType==="AGGREGATE"){let k={dataValues:l.filter(x=>x.requirement!=="READONLY").map(x=>{let R=(p[x.fieldRef]??"").trim();if(R==="")return null;let _={dataElement:x.dataElementUid,value:R};return x.categoryOptionComboUid&&(_.categoryOptionCombo=x.categoryOptionComboUid),w&&(_.orgUnit=w),C&&(_.period=C),_}).filter(x=>x!==null)};return o.trim()&&(k.note=o.trim()),JSON.stringify(k)}let b=l.filter(g=>g.requirement!=="READONLY").map(g=>{let k=(p[g.fieldRef]??"").trim();return k===""?null:{dataElement:g.dataElementUid,value:k}}).filter(g=>g!==null),y={events:[{programStage:r.bindingUid,orgUnit:w||void 0,occurredAt:new Date().toISOString().slice(0,10),dataValues:b}],dataValues:b};return o.trim()&&(y.note=o.trim()),JSON.stringify(y)}function et(){let r=qe(),p=Ye(),w=Be(),v=Qe(),o=Je(),[l,d]=u("tasks"),[h,C]=u("form"),[b,ve]=u([]),[y,g]=u(""),[k,x]=u([]),[R,_]=u([]),[L,Le]=u("ALL"),[Z,he]=u(!0),[z,f]=u({kind:"idle"}),[xe,ee]=u(!1),[G,te]=u(""),[K,ne]=u(""),[Ne,Re]=u(!1),[i,j]=u(null),[We,Ee]=u(!1),[m,V]=u(null),[q,Ie]=u(null),[ae,Ce]=u({}),[W,_e]=u([]),[re,oe]=u({}),[Ue,Fe]=u({}),[Se,Ae]=u(""),[Y,B]=u(!1),[Te,se]=u(!1),[Q,ie]=u(""),le=P(()=>{let e=new Map;for(let a of b)e.set(a.workflowId,a);return e},[b]),S=we(async()=>{he(!0);try{let[e,a]=await Promise.all([o.listCaptureWorkflows(),typeof o.listWorkflowQueue=="function"?o.listWorkflowQueue({allDevices:!0}).catch(()=>({rows:[]})):Promise.resolve({rows:[]})]),s=e.workflows.filter(c=>c.enabled);ve(s),x(a.rows??[]),s.length>0&&(g(c=>c||s[0].workflowId),te(c=>c||s[0].workflowId)),(a.rows??[]).length===0&&s.length>0&&d(c=>c==="tasks"?"workflows":c)}catch(e){f({kind:"error",message:e instanceof Error?e.message:"Could not load workflows."})}finally{he(!1)}},[o]);Pe(()=>{S()},[S]);let A=we(async e=>{if(!e){_([]);return}try{let a=await o.listCaptureRuns({workflowId:e});_(a.runs)}catch(a){f({kind:"error",message:a instanceof Error?a.message:"Could not load workflow cases."})}},[o]);Pe(()=>{y&&A(y)},[y,A]);let E=we(async e=>{j(e),C("form"),Ee(!0),V(null),Ie(null),Ce({}),_e([]),oe({}),Ae(""),se(!1),ie(""),f({kind:"idle"});try{let[a,s,c,U,F]=await Promise.all([o.getCaptureRun(e.runId).catch(()=>e),o.getCaptureRunForm(e.runId).catch(()=>null),o.getCaptureRunData(e.runId).catch(()=>({cells:{},lastUpdatedAt:null})),typeof o.getWorkflowRunReadiness=="function"?o.getWorkflowRunReadiness(e.runId).catch(()=>({readiness:{}})):Promise.resolve({readiness:{}}),typeof o.runValidation=="function"?o.runValidation(e.runId).catch(()=>({issues:[]})):Promise.resolve({issues:[]})]),ue=a,M=s,J=c;j(ue),V(M),Ie(J),Ce(U.readiness??{}),_e(F.issues??[]);let De={};for(let[$,D]of Object.entries(J?.cells??{}))De[$]=D??"";if(oe(De),M&&typeof o.getOptionSet=="function"){let $=new Set;for(let D of M.sections)for(let O of D.fields)O.optionSetUid&&$.add(O.optionSetUid);if($.size>0){let D={};await Promise.all(Array.from($).map(async O=>{try{let Ve=await o.getOptionSet(O);D[O]=(Ve.options??[]).map(H=>({code:H.code,displayName:H.displayName||H.name||H.code}))}catch{}})),Fe(O=>({...O,...D}))}}}catch(a){f({kind:"error",message:a instanceof Error?a.message:"Could not open this workflow run."})}finally{Ee(!1)}},[o]),Me=async e=>{e.preventDefault();let a=G||y;if(!(!a||!K.trim())){Re(!0),f({kind:"idle"});try{let s=await o.startCaptureRun(a,K.trim());ne(""),ee(!1),g(a),await Promise.all([S(),A(a)]),f({kind:"ok",message:`Started "${s.businessKey}".`}),await E(s)}catch(s){f({kind:"error",message:s instanceof Error?s.message:"Could not start workflow run."})}finally{Re(!1)}}},de=i?le.get(i.workflowId)??null:null,N=P(()=>[...de?.steps??[]].sort((a,s)=>a.ordinal-s.ordinal),[de]),I=P(()=>{if(!i)return null;if(i.currentStepId){let e=N.find(a=>a.stepId===i.currentStepId);if(e)return e}return N.find(e=>ae[e.stepId]==="READY")??null},[i,N,ae]),$e=P(()=>{let e=new Map;for(let a of W)a.fieldRef&&e.set(a.fieldRef,a);return e},[W]),ze=async e=>{if(e.preventDefault(),!!i){if(m){let a=[];for(let s of m.sections)for(let c of s.fields)c.requirement==="REQUIRED"&&!(re[c.fieldRef]??"").trim()&&a.push(ye(c));if(a.length>0){f({kind:"error",message:`Please complete required field${a.length===1?"":"s"}: ${a.slice(0,3).join(", ")}${a.length>3?"\u2026":""}.`});return}}B(!0),f({kind:"idle"});try{let a=I?.stepId??i.currentStepId;if(a&&typeof o.contributeWorkflowStep=="function"){let s=Ze(m,re,w.orgUnitUid,i.businessKey,Se),c=await o.contributeWorkflowStep(i.runId,a,s,p.deviceId);c.offlineQueued?f({kind:"ok",message:"Step saved to your offline queue \u2014 it will hand off automatically when the DER edge reconnects."}):c.completed?f({kind:"ok",message:"All workflow steps are complete. The compiled DHIS2 submission is saved on the edge and queued for central synchronisation."}):f({kind:"ok",message:`Step "${I?.displayName??"current step"}" submitted and handed off to the next role.`}),await Promise.all([S(),A(i.workflowId),E(i)])}else{let s=await o.advanceCaptureRun(i.runId);f({kind:"ok",message:s.completedByThisCall?"Workflow completed and queued for DHIS2 synchronisation.":"Workflow advanced to the next step."}),await Promise.all([S(),A(i.workflowId),E(i)])}}catch(a){f({kind:"error",message:a instanceof Error?a.message:"Could not submit this step."})}finally{B(!1)}}},Ge=async()=>{if(!(!i||!Q.trim()||typeof o.rejectWorkflowRun!="function")){B(!0),f({kind:"idle"});try{await o.rejectWorkflowRun(i.runId,Q.trim()),se(!1),ie(""),f({kind:"ok",message:"Workflow run marked as rejected."}),await Promise.all([S(),A(i.workflowId),E(i)])}catch(e){f({kind:"error",message:e instanceof Error?e.message:"Could not reject run."})}finally{B(!1)}}},ce=le.get(G||y)??null,Oe=P(()=>L==="ALL"?R:L==="OPEN"?R.filter(e=>e.state==="OPEN"||e.state==="AWAITING"):R.filter(e=>e.state===L),[R,L]),Ke=P(()=>k.filter(e=>e.readiness==="READY").length,[k]),T=i?.state==="COMPLETED"||i?.state==="REJECTED",pe=!!(i&&!T&&(!m||m.ownership.isMyStep)),je=(e,a)=>{if(!a)return"\u2014";let c=le.get(e)?.steps?.find(U=>U.stepId===a);return c?`${c.ordinal}. ${c.displayName}`:`${a.slice(0,8)}\u2026`};return n("div",{className:"wc-page",children:[t("style",{children:nt}),n("header",{className:"wc-header",children:[n("div",{className:"wc-header__text",children:[n("div",{className:"wc-header__title-row",children:[t("h1",{className:"wc-header__title",children:"Workflow capture"}),t("span",{className:`wc-tone ${v.isOnline?"wc-tone--ok":"wc-tone--warn"}`,title:v.isOnline?"Connected to DER edge":`Offline \u2014 ${v.queuedCount} queued`,children:v.isOnline?"Online":`Offline (${v.queuedCount} queued)`})]}),n("div",{className:"wc-meta-line",children:[t("span",{children:r.displayName||r.username}),t("span",{children:"\xB7"}),t("span",{children:w.bound?w.orgUnitDisplayName||w.orgUnitUid:"Facility not bound"}),p.deviceId&&n(ke,{children:[t("span",{children:"\xB7"}),n("code",{className:"wc-mono",children:[p.deviceId.slice(0,8),"\u2026"]})]})]})]}),n("div",{className:"wc-header__actions",children:[!i&&n(ke,{children:[t("button",{type:"button",className:"wc-btn wc-btn--secondary",onClick:()=>{S(),y&&A(y)},disabled:Z,children:Z?"Refreshing\u2026":"Refresh"}),t("button",{type:"button",className:"wc-btn wc-btn--primary",disabled:!w.bound||b.length===0,onClick:()=>{te(y||b[0]?.workflowId||""),ee(e=>!e)},children:xe?"Close form":"Start new workflow"})]}),i&&t("button",{type:"button",className:"wc-btn wc-btn--secondary",onClick:()=>{j(null),V(null),f({kind:"idle"})},children:"\u2190 Back to workflows"})]})]}),!w.bound&&t("p",{className:"wc-inline-alert wc-inline-alert--danger",children:"This device is not bound to a facility (organisation unit) yet. Ask an administrator to finish provisioning before starting or submitting workflow runs."}),z.kind==="ok"&&t("p",{className:"wc-inline-alert wc-inline-alert--ok","data-test":"wc-ok",children:z.message}),z.kind==="error"&&t("p",{className:"wc-inline-alert wc-inline-alert--danger","data-test":"wc-err",children:z.message}),xe&&!i&&n("section",{className:"wc-panel","data-test":"wc-start-panel",children:[t("div",{className:"wc-panel__head",children:t("h2",{className:"wc-panel__title",children:"Start new workflow"})}),n("form",{onSubmit:Me,className:"wc-form-grid",children:[n("label",{className:"wc-field",children:[t("span",{className:"wc-field__label",children:"Workflow"}),t("select",{className:"wc-input",value:G,onChange:e=>te(e.target.value),children:b.map(e=>n("option",{value:e.workflowId,children:[e.displayName," (",He(e.boundMetadataKind)," \xB7 ",e.steps?.length??0," step",(e.steps?.length??0)===1?"":"s",")"]},e.workflowId))})]}),n("label",{className:"wc-field",children:[t("span",{className:"wc-field__label",children:me(ce?.boundMetadataKind)?"Reporting period / facility reference":"Case or patient reference"}),n("div",{style:{display:"flex",gap:8},children:[t("input",{className:"wc-input",value:K,onChange:e=>ne(e.target.value),placeholder:me(ce?.boundMetadataKind)?`e.g. ${w.orgUnitUid||"facility"}:${X()}`:"e.g. ANC-2026-0042 or patient ID"}),me(ce?.boundMetadataKind)&&n("button",{type:"button",className:"wc-btn wc-btn--secondary",style:{whiteSpace:"nowrap"},onClick:()=>{let e=w.orgUnitUid?`${w.orgUnitUid}:`:"";ne(`${e}${X()}`)},children:["Use ",X()]})]}),t("span",{className:"wc-field__hint",children:"Unique case or reporting period ID."})]}),n("div",{className:"wc-form-actions",children:[t("button",{type:"submit",className:"wc-btn wc-btn--primary",disabled:!G||!K.trim()||Ne,children:Ne?"Starting\u2026":"Start & open first step"}),t("button",{type:"button",className:"wc-btn wc-btn--secondary",onClick:()=>ee(!1),children:"Cancel"})]})]})]}),!Z&&b.length===0&&!i&&t("section",{className:"wc-panel",children:t("p",{style:{margin:0,fontSize:14.5,color:"var(--der-ink-600)"},children:"No active workflows configured. Enable a workflow in the Admin Console to begin."})}),!i&&b.length>0&&n(ke,{children:[n("div",{className:"wc-toolbar","data-test":"der-wc-toolbar",children:[n("div",{className:"wc-seg-group",role:"tablist","aria-label":"Workflow view",children:[n("button",{type:"button",role:"tab","aria-selected":l==="tasks",className:`wc-seg-btn${l==="tasks"?" wc-seg-btn--active":""}`,onClick:()=>d("tasks"),children:["My pending tasks (",Ke,")"]}),n("button",{type:"button",role:"tab","aria-selected":l==="workflows",className:`wc-seg-btn${l==="workflows"?" wc-seg-btn--active":""}`,onClick:()=>d("workflows"),children:["All workflows (",b.length,")"]})]}),l==="workflows"&&n("div",{style:{display:"flex",alignItems:"center",gap:12,flexWrap:"wrap"},children:[t("select",{"aria-label":"Select workflow",className:"wc-input wc-input--compact",value:y,onChange:e=>g(e.target.value),children:b.map(e=>t("option",{value:e.workflowId,children:e.displayName},e.workflowId))}),t("div",{className:"wc-seg-group",role:"group","aria-label":"Filter runs by status",children:["ALL","OPEN","COMPLETED","REJECTED"].map(e=>t("button",{type:"button",className:`wc-seg-btn${L===e?" wc-seg-btn--active":""}`,onClick:()=>Le(e),children:e==="ALL"?"All":e==="OPEN"?"In progress":e==="COMPLETED"?"Completed":"Rejected"},e))})]})]}),l==="tasks"?t("section",{className:"wc-panel",children:k.length===0?t("p",{style:{margin:0,fontSize:14.5,color:"var(--der-ink-500)"},children:"No pending tasks."}):t("div",{className:"wc-table-wrap",children:n("table",{className:"wc-table",children:[t("thead",{children:n("tr",{children:[t("th",{children:"Case / reference"}),t("th",{children:"Workflow"}),t("th",{children:"Step"}),t("th",{children:"Role"}),t("th",{children:"Status"}),t("th",{children:"Updated"}),t("th",{children:"Action"})]})}),t("tbody",{children:k.map(e=>{let a=e.readiness==="READY";return n("tr",{children:[t("td",{children:t("button",{type:"button",className:"wc-link-btn wc-link-btn--strong",onClick:()=>{E({runId:e.runId,workflowId:e.workflowId,businessKey:e.businessKey,currentStepId:e.stepId,state:"OPEN",updatedAt:e.runUpdatedAt})},children:e.businessKey})}),t("td",{children:e.workflowName}),n("td",{children:[e.stepOrdinal,". ",e.stepName]}),t("td",{children:fe(e.ownerRole)}),n("td",{children:[t("span",{className:`wc-tone ${a?"wc-tone--ok":"wc-tone--warn"}`,children:a?"Ready for you":"Waiting on prior step"}),e.validationErrorCount>0&&n("span",{className:"wc-tone wc-tone--danger",style:{marginLeft:10},children:[e.validationErrorCount," issue",e.validationErrorCount===1?"":"s"]})]}),t("td",{className:"wc-muted",children:be(e.runUpdatedAt)}),t("td",{children:t("button",{type:"button",className:"wc-link-btn",onClick:()=>{E({runId:e.runId,workflowId:e.workflowId,businessKey:e.businessKey,currentStepId:e.stepId,state:"OPEN",updatedAt:e.runUpdatedAt})},children:a?"Continue \u2192":"View \u2192"})})]},`${e.runId}:${e.stepId}`)})})]})})}):t("section",{className:"wc-panel",children:Oe.length===0?t("p",{style:{margin:0,fontSize:14.5,color:"var(--der-ink-500)"},children:R.length===0?"No runs for this workflow yet.":"No runs match this filter."}):t("div",{className:"wc-table-wrap",children:n("table",{className:"wc-table",children:[t("thead",{children:n("tr",{children:[t("th",{children:"Case / reference"}),t("th",{children:"Current step"}),t("th",{children:"Status"}),t("th",{children:"Last updated"}),t("th",{children:"Action"})]})}),t("tbody",{children:Oe.map(e=>{let a=ge(e.state);return n("tr",{children:[t("td",{children:t("button",{type:"button",className:"wc-link-btn wc-link-btn--strong",onClick:()=>{E(e)},children:e.businessKey})}),t("td",{children:e.state==="COMPLETED"?"Finished":je(e.workflowId,e.currentStepId)}),t("td",{children:t("span",{className:`wc-tone ${a.tone}`,children:a.label})}),t("td",{className:"wc-muted",children:be(e.updatedAt)}),t("td",{children:t("button",{type:"button",className:"wc-link-btn",onClick:()=>{E(e)},children:"Open \u2192"})})]},e.runId)})})]})})})]}),i&&n("div",{className:"wc-workspace","data-test":"wc-run-card",children:[t("div",{className:"wc-workspace__head",children:n("div",{children:[n("div",{className:"wc-breadcrumb",children:[t("button",{type:"button",className:"wc-link-btn",onClick:()=>{j(null),V(null),f({kind:"idle"})},children:"Workflow capture"}),t("span",{children:"/"}),t("span",{children:de?.displayName??"Workflow"})]}),t("h2",{className:"wc-workspace__title",children:i.businessKey}),n("div",{className:"wc-meta-line",children:[t("span",{className:`wc-tone ${ge(i.state).tone}`,children:ge(i.state).label}),t("span",{children:"\xB7"}),n("span",{children:["Updated ",be(i.updatedAt)]}),t("span",{children:"\xB7"}),n("span",{children:["Run ID ",n("code",{className:"wc-mono",children:[i.runId.slice(0,8),"\u2026"]})]})]})]})}),n("nav",{className:"wc-tabs",role:"tablist","aria-label":"Run workspace sections",children:[t("button",{type:"button",role:"tab","aria-selected":h==="form",className:`wc-tab${h==="form"?" wc-tab--active":""}`,onClick:()=>C("form"),children:T?"Recorded values":I?`Step ${I.ordinal}: ${I.displayName}`:"Current step"}),N.length>0&&n("button",{type:"button",role:"tab","aria-selected":h==="steps",className:`wc-tab${h==="steps"?" wc-tab--active":""}`,onClick:()=>C("steps"),children:["Steps (",N.length,")"]}),t("button",{type:"button",role:"tab","aria-selected":h==="previous",className:`wc-tab${h==="previous"?" wc-tab--active":""}`,onClick:()=>C("previous"),children:"Previous entries"})]}),We?t("p",{className:"wc-muted",children:"Loading\u2026"}):h==="steps"?t("section",{className:"wc-panel",children:t("div",{className:"wc-table-wrap",children:n("table",{className:"wc-table",children:[t("thead",{children:n("tr",{children:[t("th",{children:"Step"}),t("th",{children:"Assigned role"}),t("th",{children:"Status"})]})}),t("tbody",{children:N.map(e=>{let a=e.stepId===(I?.stepId??i.currentStepId),s=a&&(!m||m.ownership.isMyStep),c=i.state==="COMPLETED"?{label:"Completed",tone:"wc-tone--ok"}:Xe(ae[e.stepId],s);return n("tr",{children:[n("td",{children:[n("strong",{style:{fontWeight:a?700:500},children:[e.ordinal,". ",e.displayName]}),a&&!T&&t("span",{className:"wc-muted",style:{marginLeft:8},children:"(active)"})]}),t("td",{children:fe(e.ownerRole)}),t("td",{children:t("span",{className:`wc-tone ${c.tone}`,children:c.label})})]},e.stepId)})})]})})}):h==="previous"?t("section",{className:"wc-panel",children:m&&m.upstreamContext.length>0?t("div",{style:{display:"flex",flexDirection:"column",gap:18},children:m.upstreamContext.map(e=>n("div",{children:[t("h4",{className:"wc-section-title",children:e.stepDisplayName}),t("dl",{className:"wc-kv-list",children:e.fields.map(a=>n("div",{className:"wc-kv-row",children:[t("dt",{children:ye(a)}),t("dd",{children:q?.cells[a.fieldRef]||"\u2014"})]},a.fieldRef))})]},e.stepId))}):q&&Object.keys(q.cells).length>0?t("dl",{className:"wc-kv-list",children:Object.entries(q.cells).map(([e,a])=>n("div",{className:"wc-kv-row",children:[t("dt",{children:t("code",{className:"wc-mono",children:e})}),t("dd",{children:a||"\u2014"})]},e))}):t("p",{className:"wc-muted",style:{margin:0,fontSize:14},children:"No earlier entries recorded."})}):n("section",{className:"wc-panel",style:{maxWidth:720},children:[m&&!m.ownership.isMyStep&&!T&&t("p",{className:"wc-inline-alert wc-inline-alert--warn",children:m.ownership.blockingReason==="DEVICE_REVOKED"?"Assigned device revoked \u2014 needs reassignment.":`Read-only \u2014 assigned to ${fe(m.ownership.ownerRole)}${m.ownership.ownerDeviceId?` (${m.ownership.ownerDeviceId.slice(0,8)}\u2026)`:""}.`}),W.length>0&&n("div",{className:"wc-issues","data-test":"wc-validation-issues",children:[n("div",{className:"wc-issues__title",children:["Validation (",W.length,")"]}),t("ul",{className:"wc-issues__list",children:W.map(e=>n("li",{className:e.severity==="ERROR"?"wc-tone--danger":"wc-tone--warn",children:[n("strong",{children:[e.severity==="ERROR"?"Error":"Notice",":"]})," ",e.message]},e.issueId))})]}),n("form",{onSubmit:ze,className:"wc-form-grid",children:[m&&m.sections.length>0?m.sections.map((e,a)=>n("div",{className:"wc-section-block",children:[e.displayName&&t("h4",{className:"wc-section-title",children:e.displayName}),t("div",{className:"wc-fields-stack",children:e.fields.map(s=>{let c=re[s.fieldRef]??"",U=!pe||s.requirement==="READONLY",F=$e.get(s.fieldRef),ue=s.optionSetUid?Ue[s.optionSetUid]:void 0;return n("label",{className:"wc-field",children:[n("span",{className:"wc-field__label",children:[ye(s),s.requirement==="REQUIRED"&&t("span",{className:"wc-tone--danger","aria-hidden":"true",children:" *"}),s.requirement==="READONLY"&&t("span",{className:"wc-muted",children:" (read-only)"})]}),tt(s,c,U,ue,M=>oe(J=>({...J,[s.fieldRef]:M}))),F&&t("span",{className:`wc-field__hint ${F.severity==="ERROR"?"wc-tone--danger":"wc-tone--warn"}`,children:F.message})]},s.fieldRef)})})]},e.sectionUid??`sec-${a}`)):!T&&n("label",{className:"wc-field",children:[t("span",{className:"wc-field__label",children:"Review note (optional)"}),t("textarea",{className:"wc-input wc-textarea",rows:3,disabled:!pe,value:Se,onChange:e=>Ae(e.target.value),placeholder:"Optional handoff note\u2026"})]}),!T&&n("div",{className:"wc-form-actions",children:[t("button",{type:"submit",className:"wc-btn wc-btn--primary",disabled:!pe||Y,children:Y?"Submitting\u2026":N.length>0&&I&&I.ordinal===N[N.length-1].ordinal?"Complete workflow":"Submit & hand off"}),typeof o.rejectWorkflowRun=="function"&&t("button",{type:"button",className:"wc-btn wc-btn--ghost-danger",disabled:Y,onClick:()=>se(e=>!e),children:Te?"Cancel":"Reject"})]})]}),Te&&!T&&n("div",{className:"wc-reject-box",children:[n("label",{className:"wc-field",children:[t("span",{className:"wc-field__label",children:"Rejection reason"}),t("input",{className:"wc-input",value:Q,onChange:e=>ie(e.target.value),placeholder:"Reason for rejecting\u2026"})]}),t("div",{className:"wc-form-actions",children:t("button",{type:"button",className:"wc-btn wc-btn--danger",disabled:!Q.trim()||Y,onClick:()=>{Ge()},children:"Confirm rejection"})})]})]})]})]})}function tt(r,p,w,v,o){let l=r.valueType;return v&&v.length>0?n("select",{className:"wc-input",value:p,disabled:w,onChange:d=>o(d.target.value),children:[t("option",{value:"",children:"\u2014 Select \u2014"}),v.map(d=>t("option",{value:d.code,children:d.displayName},d.code))]}):l==="BOOLEAN"||l==="TRUE_ONLY"?n("span",{className:"wc-checkbox-row",children:[t("input",{type:"checkbox",checked:p==="true",disabled:w,onChange:d=>o(d.target.checked?"true":l==="TRUE_ONLY"?"":"false")}),t("span",{children:p==="true"?"Yes":"No"})]}):l==="LONG_TEXT"?t("textarea",{className:"wc-input wc-textarea",rows:3,value:p,disabled:w,onChange:d=>o(d.target.value)}):l==="NUMBER"||l==="INTEGER"||l==="INTEGER_POSITIVE"||l==="INTEGER_NEGATIVE"||l==="INTEGER_ZERO_OR_POSITIVE"||l==="PERCENTAGE"||l==="UNIT_INTERVAL"?t("input",{type:"number",className:"wc-input",value:p,disabled:w,step:l.startsWith("INTEGER")?"1":"any",onChange:d=>o(d.target.value)}):l==="DATE"?t("input",{type:"date",className:"wc-input",value:p,disabled:w,onChange:d=>o(d.target.value)}):l==="DATETIME"?t("input",{type:"datetime-local",className:"wc-input",value:p,disabled:w,onChange:d=>o(d.target.value)}):l==="TIME"?t("input",{type:"time",className:"wc-input",value:p,disabled:w,onChange:d=>o(d.target.value)}):t("input",{type:"text",className:"wc-input",value:p,disabled:w,onChange:d=>o(d.target.value)})}var nt=`
.wc-page {
  display: flex;
  flex-direction: column;
  gap: 12px;
  width: 100%;
  max-width: none;
  margin: 0;
  padding: 10px 18px 22px;
  background: transparent;
  color: var(--der-ink-800, #1f2f46);
  line-height: 1.5;
  box-sizing: border-box;
}

.wc-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding-bottom: 8px;
  border-bottom: 1px solid var(--der-border-subtle, #e3e8ef);
}

.wc-header__text {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}

.wc-header__title-row {
  display: flex;
  align-items: baseline;
  gap: 10px;
  flex-wrap: wrap;
}

.wc-header__title {
  margin: 0;
  font-size: 20px;
  line-height: 1.2;
  font-weight: 700;
  color: var(--der-ink-900, #0f1c2e);
  letter-spacing: -0.015em;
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

.wc-tabs {
  display: flex;
  align-items: center;
  gap: 18px;
  border-bottom: 1px solid var(--der-border-subtle, #e3e8ef);
  overflow-x: auto;
  margin-top: -4px;
}

.wc-tab {
  appearance: none;
  background: transparent;
  border: none;
  border-bottom: 2px solid transparent;
  padding: 6px 2px;
  margin-bottom: -1px;
  font-size: 13.5px;
  font-weight: 500;
  color: var(--der-ink-500, #64748b);
  cursor: pointer;
  white-space: nowrap;
}

.wc-tab:hover { color: var(--der-ink-900, #0f1c2e); }

.wc-tab--active {
  color: var(--der-ink-900, #0f1c2e);
  font-weight: 600;
  border-bottom-color: var(--der-ink-900, #0f1c2e);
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
  gap: 10px;
  padding: 0;
  background: transparent;
  border: none;
}

.wc-panel__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
  padding-bottom: 6px;
  border-bottom: 1px solid var(--der-border-subtle, #e3e8ef);
}

.wc-panel__title {
  margin: 0;
  font-size: 15.5px;
  font-weight: 600;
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
  max-width: 100%;
  table-layout: fixed;
  border-collapse: collapse;
  background: transparent;
}

.wc-table thead th {
  text-align: left;
  font-size: 11.5px;
  font-weight: 600;
  text-transform: uppercase;
  letter-spacing: 0.04em;
  color: var(--der-ink-500, #64748b);
  padding: 7px 12px 7px 0;
  border-bottom: 1px solid var(--der-border-subtle, #e3e8ef);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.wc-table tbody td {
  padding: 7px 12px 7px 0;
  font-size: 13.5px;
  color: var(--der-ink-800, #1f2f46);
  border-bottom: 1px solid var(--der-border-subtle, #e3e8ef);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  vertical-align: middle;
}

.wc-table thead th:last-child,
.wc-table tbody td:last-child {
  padding-right: 0;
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
  gap: 12px;
}

.wc-breadcrumb {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  color: var(--der-ink-500, #64748b);
  margin-bottom: 2px;
}

.wc-workspace__title {
  margin: 0 0 3px;
  font-size: 17px;
  font-weight: 700;
  color: var(--der-ink-900, #0f1c2e);
}

.wc-grid-2 {
  display: grid;
  grid-template-columns: minmax(0, 1.45fr) minmax(0, 1fr);
  column-gap: 28px;
  row-gap: 14px;
  align-items: start;
}

.wc-form-grid {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.wc-section-block {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.wc-section-title {
  margin: 0;
  font-size: 12px;
  font-weight: 700;
  text-transform: uppercase;
  letter-spacing: 0.04em;
  color: var(--der-ink-500, #64748b);
}

.wc-fields-stack {
  display: flex;
  flex-direction: column;
  gap: 10px;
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
  margin: 4px 0 0;
}

.wc-kv-row {
  display: grid;
  grid-template-columns: minmax(130px, 180px) minmax(0, 1fr);
  gap: 12px;
  padding: 6px 0;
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
`;export{et as default};

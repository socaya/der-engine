/* @der-app {"appKey":"workflow-capture","displayName":"Workflow capture","module":"Data","version":"0.1.0-alpha.1","requiresDerApi":"1.0.0"} */
import{useCallback as fe,useEffect as We,useMemo as P,useRef as Be,useState as d}from"react";import{useAuth as Qe,useDevice as Je,useOrgUnitBinding as He,useOnlineStatus as Xe,useDerApi as Ze}from"@der/app-sdk";import{Fragment as ve,jsx as t,jsxs as a}from"react/jsx-runtime";function me(r){return r?r.replace(/^ROLE_/i,"").toLowerCase().replace(/_/g," ").replace(/\b\w/g,l=>l.toUpperCase()):"Any assigned role"}function et(r){switch(r){case"DATA_SET":case"DATA_SET_SECTION":case"DATA_ELEMENT":return"Aggregate report";case"PROGRAM":case"PROGRAM_SECTION":case"PROGRAM_STAGE":case"PROGRAM_STAGE_SECTION":return"Patient / event program";case"TRACKED_ENTITY_TYPE":case"TRACKED_ENTITY_ATTRIBUTE":return"Tracked entity";default:return"Workflow"}}function ge(r){return r==="DATA_SET"||r==="DATA_SET_SECTION"||r==="DATA_ELEMENT"}function be(r){switch(r){case"OPEN":return{label:"In progress",tone:"wc-tone--info"};case"AWAITING":return{label:"Awaiting next step",tone:"wc-tone--warn"};case"COMPLETED":return{label:"Completed \xB7 queued for DHIS2",tone:"wc-tone--ok"};case"REJECTED":return{label:"Rejected",tone:"wc-tone--danger"}}}function tt(r,l){switch(r){case"COMPLETE":return{label:"Completed",tone:"wc-tone--ok"};case"READY":return l?{label:"Ready \u2014 your turn",tone:"wc-tone--ok"}:{label:"Ready \u2014 another role",tone:"wc-tone--info"};case"IN_PROGRESS":return{label:"In progress",tone:"wc-tone--info"};case"BLOCKED":return{label:"Waiting on earlier step",tone:"wc-tone--warn"};default:return{label:"Pending",tone:"wc-tone--neutral"}}}function ye(r){if(!r)return"\u2014";let l=new Date(r);return Number.isNaN(l.getTime())?r:l.toLocaleString(void 0,{month:"short",day:"numeric",hour:"2-digit",minute:"2-digit"})}function ke(r){return r.categoryOptionComboDisplayName&&r.categoryOptionComboDisplayName!=="default"?`${r.dataElementDisplayName} \u2014 ${r.categoryOptionComboDisplayName}`:r.dataElementDisplayName||r.fieldRef}function X(){let r=new Date,l=r.getFullYear(),c=String(r.getMonth()+1).padStart(2,"0");return`${l}${c}`}function nt(r,l,c,k,u){let p=[];if(r)for(let m of r.sections)for(let h of m.fields)p.push(h);let i=k.split(":"),O=i[i.length-1]??"",v=/^\d{4}(?:\d{2}|Q[1-4]|W\d{1,2})?$/.test(O)?O:X();if(!r||r.formType==="AGGREGATE"){let h={dataValues:p.filter(y=>y.requirement!=="READONLY").map(y=>{let z=(l[y.fieldRef]??"").trim();if(z==="")return null;let N={dataElement:y.dataElementUid,value:z};return y.categoryOptionComboUid&&(N.categoryOptionCombo=y.categoryOptionComboUid),c&&(N.orgUnit=c),v&&(N.period=v),N}).filter(y=>y!==null)};return u.trim()&&(h.note=u.trim()),JSON.stringify(h)}let C=p.filter(m=>m.requirement!=="READONLY").map(m=>{let h=(l[m.fieldRef]??"").trim();return h===""?null:{dataElement:m.dataElementUid,value:h}}).filter(m=>m!==null),$={events:[{programStage:r.bindingUid,orgUnit:c||void 0,occurredAt:new Date().toISOString().slice(0,10),dataValues:C}],dataValues:C};return u.trim()&&($.note=u.trim()),JSON.stringify($)}function at(){let r=Qe(),l=Je(),c=He(),k=Xe(),u=Ze(),p=Be(u);p.current=u;let[i,O]=d("tasks"),[v,C]=d("form"),[x,$]=d([]),[m,h]=d(""),[y,z]=d([]),[N,he]=d([]),[L,Ue]=d("ALL"),[Z,xe]=d(!0),[G,f]=d({kind:"idle"}),[Ne,ee]=d(!1),[K,te]=d(""),[j,ne]=d(""),[Re,Ee]=d(!1),[o,V]=d(null),[Fe,Ie]=d(!1),[g,q]=d(null),[Y,Ce]=d(null),[ae,_e]=d({}),[W,Se]=d([]),[re,oe]=d({}),[Me,$e]=d({}),[Ae,Te]=d(""),[B,Q]=d(!1),[Oe,se]=d(!1),[J,ie]=d(""),le=P(()=>{let e=new Map;for(let n of x)e.set(n.workflowId,n);return e},[x]),_=fe(async()=>{let e=p.current;xe(!0);try{let[n,s]=await Promise.all([e.listCaptureWorkflows(),typeof e.listWorkflowQueue=="function"?e.listWorkflowQueue({allDevices:!0}).catch(()=>({rows:[]})):Promise.resolve({rows:[]})]),w=n.workflows.filter(b=>b.enabled);$(w),z(s.rows??[]),f(b=>b.kind==="error"?{kind:"idle"}:b),w.length>0&&(h(b=>b||w[0].workflowId),te(b=>b||w[0].workflowId)),(s.rows??[]).length===0&&w.length>0&&O(b=>b==="tasks"?"workflows":b)}catch(n){f({kind:"error",message:n instanceof Error?n.message:"Could not load workflows."})}finally{xe(!1)}},[]);We(()=>{_()},[_]);let S=fe(async e=>{if(!e){he([]);return}try{let n=await p.current.listCaptureRuns({workflowId:e});he(n.runs)}catch(n){f({kind:"error",message:n instanceof Error?n.message:"Could not load workflow cases."})}},[]);We(()=>{m&&S(m)},[m,S]);let E=fe(async e=>{V(e),C("form"),Ie(!0),q(null),Ce(null),_e({}),Se([]),oe({}),Te(""),se(!1),ie(""),f({kind:"idle"});try{let n=p.current,[s,w,b,U,ue]=await Promise.all([n.getCaptureRun(e.runId).catch(()=>e),n.getCaptureRunForm(e.runId).catch(()=>null),n.getCaptureRunData(e.runId).catch(()=>({cells:{},lastUpdatedAt:null})),typeof n.getWorkflowRunReadiness=="function"?n.getWorkflowRunReadiness(e.runId).catch(()=>({readiness:{}})):Promise.resolve({readiness:{}}),typeof n.runValidation=="function"?n.runValidation(e.runId).catch(()=>({issues:[]})):Promise.resolve({issues:[]})]),we=s,F=w,Pe=b;V(we),q(F),Ce(Pe),_e(U.readiness??{}),Se(ue.issues??[]);let Le={};for(let[M,D]of Object.entries(Pe?.cells??{}))Le[M]=D??"";if(oe(Le),F&&typeof n.getOptionSet=="function"){let M=new Set;for(let D of F.sections)for(let T of D.fields)T.optionSetUid&&M.add(T.optionSetUid);if(M.size>0){let D={};await Promise.all(Array.from(M).map(async T=>{try{let Ye=await n.getOptionSet(T);D[T]=(Ye.options??[]).map(H=>({code:H.code,displayName:H.displayName||H.name||H.code}))}catch{}})),$e(T=>({...T,...D}))}}}catch(n){f({kind:"error",message:n instanceof Error?n.message:"Could not open this workflow run."})}finally{Ie(!1)}},[]),ze=async e=>{e.preventDefault();let n=K||m;if(!(!n||!j.trim())){Ee(!0),f({kind:"idle"});try{let s=await u.startCaptureRun(n,j.trim());ne(""),ee(!1),h(n),await Promise.all([_(),S(n)]),f({kind:"ok",message:`Started "${s.businessKey}".`}),await E(s)}catch(s){f({kind:"error",message:s instanceof Error?s.message:"Could not start workflow run."})}finally{Ee(!1)}}},de=o?le.get(o.workflowId)??null:null,R=P(()=>[...de?.steps??[]].sort((n,s)=>n.ordinal-s.ordinal),[de]),I=P(()=>{if(!o)return null;if(o.currentStepId){let e=R.find(n=>n.stepId===o.currentStepId);if(e)return e}return R.find(e=>ae[e.stepId]==="READY")??null},[o,R,ae]),Ge=P(()=>{let e=new Map;for(let n of W)n.fieldRef&&e.set(n.fieldRef,n);return e},[W]),Ke=async e=>{if(e.preventDefault(),!!o){if(g){let n=[];for(let s of g.sections)for(let w of s.fields)w.requirement==="REQUIRED"&&!(re[w.fieldRef]??"").trim()&&n.push(ke(w));if(n.length>0){f({kind:"error",message:`Please complete required field${n.length===1?"":"s"}: ${n.slice(0,3).join(", ")}${n.length>3?"\u2026":""}.`});return}}Q(!0),f({kind:"idle"});try{let n=I?.stepId??o.currentStepId;if(n&&typeof u.contributeWorkflowStep=="function"){let s=nt(g,re,c.orgUnitUid,o.businessKey,Ae),w=await u.contributeWorkflowStep(o.runId,n,s,l.deviceId);w.offlineQueued?f({kind:"ok",message:"Step saved to your offline queue \u2014 it will hand off automatically when the DER edge reconnects."}):w.completed?f({kind:"ok",message:"All workflow steps are complete. The compiled DHIS2 submission is saved on the edge and queued for central synchronisation."}):f({kind:"ok",message:`Step "${I?.displayName??"current step"}" submitted and handed off to the next role.`}),await Promise.all([_(),S(o.workflowId),E(o)])}else{let s=await u.advanceCaptureRun(o.runId);f({kind:"ok",message:s.completedByThisCall?"Workflow completed and queued for DHIS2 synchronisation.":"Workflow advanced to the next step."}),await Promise.all([_(),S(o.workflowId),E(o)])}}catch(n){f({kind:"error",message:n instanceof Error?n.message:"Could not submit this step."})}finally{Q(!1)}}},je=async()=>{if(!(!o||!J.trim()||typeof u.rejectWorkflowRun!="function")){Q(!0),f({kind:"idle"});try{await u.rejectWorkflowRun(o.runId,J.trim()),se(!1),ie(""),f({kind:"ok",message:"Workflow run marked as rejected."}),await Promise.all([_(),S(o.workflowId),E(o)])}catch(e){f({kind:"error",message:e instanceof Error?e.message:"Could not reject run."})}finally{Q(!1)}}},ce=le.get(K||m)??null,De=P(()=>L==="ALL"?N:L==="OPEN"?N.filter(e=>e.state==="OPEN"||e.state==="AWAITING"):N.filter(e=>e.state===L),[N,L]),Ve=P(()=>y.filter(e=>e.readiness==="READY").length,[y]),A=o?.state==="COMPLETED"||o?.state==="REJECTED",pe=!!(o&&!A&&(!g||g.ownership.isMyStep)),qe=(e,n)=>{if(!n)return"\u2014";let w=le.get(e)?.steps?.find(b=>b.stepId===n);return w?`${w.ordinal}. ${w.displayName}`:`${n.slice(0,8)}\u2026`};return a("div",{className:"wc-page",children:[t("style",{children:ot}),a("header",{className:"wc-header",children:[a("div",{className:"wc-header__text",children:[a("div",{className:"wc-header__title-row",children:[t("h1",{className:"wc-header__title",children:"Workflow capture"}),t("span",{className:`wc-tone ${k.isOnline?"wc-tone--ok":"wc-tone--warn"}`,title:k.isOnline?"Connected to DER edge":`Offline \u2014 ${k.queuedCount} queued`,children:k.isOnline?"Online":`Offline (${k.queuedCount} queued)`})]}),a("div",{className:"wc-meta-line",children:[t("span",{children:r.displayName||r.username}),t("span",{children:"\xB7"}),t("span",{children:c.bound?c.orgUnitDisplayName||c.orgUnitUid:"Facility not bound"}),l.deviceId&&a(ve,{children:[t("span",{children:"\xB7"}),a("code",{className:"wc-mono",children:[l.deviceId.slice(0,8),"\u2026"]})]})]})]}),a("div",{className:"wc-header__actions",children:[!o&&a(ve,{children:[t("button",{type:"button",className:"wc-btn wc-btn--secondary",onClick:()=>{_(),m&&S(m)},disabled:Z,children:Z?"Refreshing\u2026":"Refresh"}),t("button",{type:"button",className:"wc-btn wc-btn--primary",disabled:!c.bound||x.length===0,onClick:()=>{te(m||x[0]?.workflowId||""),ee(e=>!e)},children:Ne?"Close form":"Start new workflow"})]}),o&&t("button",{type:"button",className:"wc-btn wc-btn--secondary",onClick:()=>{V(null),q(null),f({kind:"idle"})},children:"\u2190 Back to workflows"})]})]}),!c.bound&&t("p",{className:"wc-inline-alert wc-inline-alert--danger",children:"This device is not bound to a facility (organisation unit) yet. Ask an administrator to finish provisioning before starting or submitting workflow runs."}),G.kind==="ok"&&t("p",{className:"wc-inline-alert wc-inline-alert--ok","data-test":"wc-ok",children:G.message}),G.kind==="error"&&t("p",{className:"wc-inline-alert wc-inline-alert--danger","data-test":"wc-err",children:G.message}),Ne&&!o&&a("section",{className:"wc-panel","data-test":"wc-start-panel",children:[t("div",{className:"wc-panel__head",children:t("h2",{className:"wc-panel__title",children:"Start new workflow"})}),a("form",{onSubmit:ze,className:"wc-form-grid",children:[a("label",{className:"wc-field",children:[t("span",{className:"wc-field__label",children:"Workflow"}),t("select",{className:"wc-input",value:K,onChange:e=>te(e.target.value),children:x.map(e=>a("option",{value:e.workflowId,children:[e.displayName," (",et(e.boundMetadataKind)," \xB7 ",e.steps?.length??0," step",(e.steps?.length??0)===1?"":"s",")"]},e.workflowId))})]}),a("label",{className:"wc-field",children:[t("span",{className:"wc-field__label",children:ge(ce?.boundMetadataKind)?"Reporting period / facility reference":"Case or patient reference"}),a("div",{style:{display:"flex",gap:8},children:[t("input",{className:"wc-input",value:j,onChange:e=>ne(e.target.value),placeholder:ge(ce?.boundMetadataKind)?`e.g. ${c.orgUnitUid||"facility"}:${X()}`:"e.g. ANC-2026-0042 or patient ID"}),ge(ce?.boundMetadataKind)&&a("button",{type:"button",className:"wc-btn wc-btn--secondary",style:{whiteSpace:"nowrap"},onClick:()=>{let e=c.orgUnitUid?`${c.orgUnitUid}:`:"";ne(`${e}${X()}`)},children:["Use ",X()]})]}),t("span",{className:"wc-field__hint",children:"Unique case or reporting period ID."})]}),a("div",{className:"wc-form-actions",children:[t("button",{type:"submit",className:"wc-btn wc-btn--primary",disabled:!K||!j.trim()||Re,children:Re?"Starting\u2026":"Start & open first step"}),t("button",{type:"button",className:"wc-btn wc-btn--secondary",onClick:()=>ee(!1),children:"Cancel"})]})]})]}),!Z&&x.length===0&&!o&&t("section",{className:"wc-panel",children:t("p",{style:{margin:0,fontSize:14.5,color:"var(--der-ink-600)"},children:"No active workflows configured. Enable a workflow in the Admin Console to begin."})}),!o&&x.length>0&&a(ve,{children:[a("div",{className:"wc-toolbar","data-test":"der-wc-toolbar",children:[a("div",{className:"wc-seg-group",role:"tablist","aria-label":"Workflow view",children:[a("button",{type:"button",role:"tab","aria-selected":i==="tasks",className:`wc-seg-btn${i==="tasks"?" wc-seg-btn--active":""}`,onClick:()=>O("tasks"),children:["My pending tasks (",Ve,")"]}),a("button",{type:"button",role:"tab","aria-selected":i==="workflows",className:`wc-seg-btn${i==="workflows"?" wc-seg-btn--active":""}`,onClick:()=>O("workflows"),children:["All workflows (",x.length,")"]})]}),i==="workflows"&&a("div",{style:{display:"flex",alignItems:"center",gap:12,flexWrap:"wrap"},children:[t("select",{"aria-label":"Select workflow",className:"wc-input wc-input--compact",value:m,onChange:e=>h(e.target.value),children:x.map(e=>t("option",{value:e.workflowId,children:e.displayName},e.workflowId))}),t("div",{className:"wc-seg-group",role:"group","aria-label":"Filter runs by status",children:["ALL","OPEN","COMPLETED","REJECTED"].map(e=>t("button",{type:"button",className:`wc-seg-btn${L===e?" wc-seg-btn--active":""}`,onClick:()=>Ue(e),children:e==="ALL"?"All":e==="OPEN"?"In progress":e==="COMPLETED"?"Completed":"Rejected"},e))})]})]}),i==="tasks"?t("section",{className:"wc-panel",children:y.length===0?t("p",{style:{margin:0,fontSize:14.5,color:"var(--der-ink-500)"},children:"No pending tasks."}):t("div",{className:"wc-table-wrap",children:a("table",{className:"wc-table",children:[t("thead",{children:a("tr",{children:[t("th",{children:"Case / reference"}),t("th",{children:"Workflow"}),t("th",{children:"Step"}),t("th",{children:"Role"}),t("th",{children:"Status"}),t("th",{children:"Updated"}),t("th",{children:"Action"})]})}),t("tbody",{children:y.map(e=>{let n=e.readiness==="READY";return a("tr",{children:[t("td",{children:t("button",{type:"button",className:"wc-link-btn wc-link-btn--strong",onClick:()=>{E({runId:e.runId,workflowId:e.workflowId,businessKey:e.businessKey,currentStepId:e.stepId,state:"OPEN",updatedAt:e.runUpdatedAt})},children:e.businessKey})}),t("td",{children:e.workflowName}),a("td",{children:[e.stepOrdinal,". ",e.stepName]}),t("td",{children:me(e.ownerRole)}),a("td",{children:[t("span",{className:`wc-tone ${n?"wc-tone--ok":"wc-tone--warn"}`,children:n?"Ready for you":"Waiting on prior step"}),e.validationErrorCount>0&&a("span",{className:"wc-tone wc-tone--danger",style:{marginLeft:10},children:[e.validationErrorCount," issue",e.validationErrorCount===1?"":"s"]})]}),t("td",{className:"wc-muted",children:ye(e.runUpdatedAt)}),t("td",{children:t("button",{type:"button",className:"wc-link-btn",onClick:()=>{E({runId:e.runId,workflowId:e.workflowId,businessKey:e.businessKey,currentStepId:e.stepId,state:"OPEN",updatedAt:e.runUpdatedAt})},children:n?"Continue \u2192":"View \u2192"})})]},`${e.runId}:${e.stepId}`)})})]})})}):t("section",{className:"wc-panel",children:De.length===0?t("p",{style:{margin:0,fontSize:14.5,color:"var(--der-ink-500)"},children:N.length===0?"No runs for this workflow yet.":"No runs match this filter."}):t("div",{className:"wc-table-wrap",children:a("table",{className:"wc-table",children:[t("thead",{children:a("tr",{children:[t("th",{children:"Case / reference"}),t("th",{children:"Current step"}),t("th",{children:"Status"}),t("th",{children:"Last updated"}),t("th",{children:"Action"})]})}),t("tbody",{children:De.map(e=>{let n=be(e.state);return a("tr",{children:[t("td",{children:t("button",{type:"button",className:"wc-link-btn wc-link-btn--strong",onClick:()=>{E(e)},children:e.businessKey})}),t("td",{children:e.state==="COMPLETED"?"Finished":qe(e.workflowId,e.currentStepId)}),t("td",{children:t("span",{className:`wc-tone ${n.tone}`,children:n.label})}),t("td",{className:"wc-muted",children:ye(e.updatedAt)}),t("td",{children:t("button",{type:"button",className:"wc-link-btn",onClick:()=>{E(e)},children:"Open \u2192"})})]},e.runId)})})]})})})]}),o&&a("div",{className:"wc-workspace","data-test":"wc-run-card",children:[t("div",{className:"wc-workspace__head",children:a("div",{children:[a("div",{className:"wc-breadcrumb",children:[t("button",{type:"button",className:"wc-link-btn",onClick:()=>{V(null),q(null),f({kind:"idle"})},children:"Workflow capture"}),t("span",{children:"/"}),t("span",{children:de?.displayName??"Workflow"})]}),t("h2",{className:"wc-workspace__title",children:o.businessKey}),a("div",{className:"wc-meta-line",children:[t("span",{className:`wc-tone ${be(o.state).tone}`,children:be(o.state).label}),t("span",{children:"\xB7"}),a("span",{children:["Updated ",ye(o.updatedAt)]}),t("span",{children:"\xB7"}),a("span",{children:["Run ID ",a("code",{className:"wc-mono",children:[o.runId.slice(0,8),"\u2026"]})]})]})]})}),a("nav",{className:"wc-tabs",role:"tablist","aria-label":"Run workspace sections",children:[t("button",{type:"button",role:"tab","aria-selected":v==="form",className:`wc-tab${v==="form"?" wc-tab--active":""}`,onClick:()=>C("form"),children:A?"Recorded values":I?`Step ${I.ordinal}: ${I.displayName}`:"Current step"}),R.length>0&&a("button",{type:"button",role:"tab","aria-selected":v==="steps",className:`wc-tab${v==="steps"?" wc-tab--active":""}`,onClick:()=>C("steps"),children:["Steps (",R.length,")"]}),t("button",{type:"button",role:"tab","aria-selected":v==="previous",className:`wc-tab${v==="previous"?" wc-tab--active":""}`,onClick:()=>C("previous"),children:"Previous entries"})]}),Fe?t("p",{className:"wc-muted",children:"Loading\u2026"}):v==="steps"?t("section",{className:"wc-panel",children:t("div",{className:"wc-table-wrap",children:a("table",{className:"wc-table",children:[t("thead",{children:a("tr",{children:[t("th",{children:"Step"}),t("th",{children:"Assigned role"}),t("th",{children:"Status"})]})}),t("tbody",{children:R.map(e=>{let n=e.stepId===(I?.stepId??o.currentStepId),s=n&&(!g||g.ownership.isMyStep),w=o.state==="COMPLETED"?{label:"Completed",tone:"wc-tone--ok"}:tt(ae[e.stepId],s);return a("tr",{children:[a("td",{children:[a("strong",{style:{fontWeight:n?700:500},children:[e.ordinal,". ",e.displayName]}),n&&!A&&t("span",{className:"wc-muted",style:{marginLeft:8},children:"(active)"})]}),t("td",{children:me(e.ownerRole)}),t("td",{children:t("span",{className:`wc-tone ${w.tone}`,children:w.label})})]},e.stepId)})})]})})}):v==="previous"?t("section",{className:"wc-panel",children:g&&g.upstreamContext.length>0?t("div",{style:{display:"flex",flexDirection:"column",gap:18},children:g.upstreamContext.map(e=>a("div",{children:[t("h4",{className:"wc-section-title",children:e.stepDisplayName}),t("dl",{className:"wc-kv-list",children:e.fields.map(n=>a("div",{className:"wc-kv-row",children:[t("dt",{children:ke(n)}),t("dd",{children:Y?.cells[n.fieldRef]||"\u2014"})]},n.fieldRef))})]},e.stepId))}):Y&&Object.keys(Y.cells).length>0?t("dl",{className:"wc-kv-list",children:Object.entries(Y.cells).map(([e,n])=>a("div",{className:"wc-kv-row",children:[t("dt",{children:t("code",{className:"wc-mono",children:e})}),t("dd",{children:n||"\u2014"})]},e))}):t("p",{className:"wc-muted",style:{margin:0,fontSize:14},children:"No earlier entries recorded."})}):a("section",{className:"wc-panel",style:{maxWidth:720},children:[g&&!g.ownership.isMyStep&&!A&&t("p",{className:"wc-inline-alert wc-inline-alert--warn",children:g.ownership.blockingReason==="DEVICE_REVOKED"?"Assigned device revoked \u2014 needs reassignment.":`Read-only \u2014 assigned to ${me(g.ownership.ownerRole)}${g.ownership.ownerDeviceId?` (${g.ownership.ownerDeviceId.slice(0,8)}\u2026)`:""}.`}),W.length>0&&a("div",{className:"wc-issues","data-test":"wc-validation-issues",children:[a("div",{className:"wc-issues__title",children:["Validation (",W.length,")"]}),t("ul",{className:"wc-issues__list",children:W.map(e=>a("li",{className:e.severity==="ERROR"?"wc-tone--danger":"wc-tone--warn",children:[a("strong",{children:[e.severity==="ERROR"?"Error":"Notice",":"]})," ",e.message]},e.issueId))})]}),a("form",{onSubmit:Ke,className:"wc-form-grid",children:[g&&g.sections.length>0?g.sections.map((e,n)=>a("div",{className:"wc-section-block",children:[e.displayName&&t("h4",{className:"wc-section-title",children:e.displayName}),t("div",{className:"wc-fields-stack",children:e.fields.map(s=>{let w=re[s.fieldRef]??"",b=!pe||s.requirement==="READONLY",U=Ge.get(s.fieldRef),ue=s.optionSetUid?Me[s.optionSetUid]:void 0;return a("label",{className:"wc-field",children:[a("span",{className:"wc-field__label",children:[ke(s),s.requirement==="REQUIRED"&&t("span",{className:"wc-tone--danger","aria-hidden":"true",children:" *"}),s.requirement==="READONLY"&&t("span",{className:"wc-muted",children:" (read-only)"})]}),rt(s,w,b,ue,we=>oe(F=>({...F,[s.fieldRef]:we}))),U&&t("span",{className:`wc-field__hint ${U.severity==="ERROR"?"wc-tone--danger":"wc-tone--warn"}`,children:U.message})]},s.fieldRef)})})]},e.sectionUid??`sec-${n}`)):!A&&a("label",{className:"wc-field",children:[t("span",{className:"wc-field__label",children:"Review note (optional)"}),t("textarea",{className:"wc-input wc-textarea",rows:3,disabled:!pe,value:Ae,onChange:e=>Te(e.target.value),placeholder:"Optional handoff note\u2026"})]}),!A&&a("div",{className:"wc-form-actions",children:[t("button",{type:"submit",className:"wc-btn wc-btn--primary",disabled:!pe||B,children:B?"Submitting\u2026":R.length>0&&I&&I.ordinal===R[R.length-1].ordinal?"Complete workflow":"Submit & hand off"}),typeof u.rejectWorkflowRun=="function"&&t("button",{type:"button",className:"wc-btn wc-btn--ghost-danger",disabled:B,onClick:()=>se(e=>!e),children:Oe?"Cancel":"Reject"})]})]}),Oe&&!A&&a("div",{className:"wc-reject-box",children:[a("label",{className:"wc-field",children:[t("span",{className:"wc-field__label",children:"Rejection reason"}),t("input",{className:"wc-input",value:J,onChange:e=>ie(e.target.value),placeholder:"Reason for rejecting\u2026"})]}),t("div",{className:"wc-form-actions",children:t("button",{type:"button",className:"wc-btn wc-btn--danger",disabled:!J.trim()||B,onClick:()=>{je()},children:"Confirm rejection"})})]})]})]})]})}function rt(r,l,c,k,u){let p=r.valueType;return k&&k.length>0?a("select",{className:"wc-input",value:l,disabled:c,onChange:i=>u(i.target.value),children:[t("option",{value:"",children:"\u2014 Select \u2014"}),k.map(i=>t("option",{value:i.code,children:i.displayName},i.code))]}):p==="BOOLEAN"||p==="TRUE_ONLY"?a("span",{className:"wc-checkbox-row",children:[t("input",{type:"checkbox",checked:l==="true",disabled:c,onChange:i=>u(i.target.checked?"true":p==="TRUE_ONLY"?"":"false")}),t("span",{children:l==="true"?"Yes":"No"})]}):p==="LONG_TEXT"?t("textarea",{className:"wc-input wc-textarea",rows:3,value:l,disabled:c,onChange:i=>u(i.target.value)}):p==="NUMBER"||p==="INTEGER"||p==="INTEGER_POSITIVE"||p==="INTEGER_NEGATIVE"||p==="INTEGER_ZERO_OR_POSITIVE"||p==="PERCENTAGE"||p==="UNIT_INTERVAL"?t("input",{type:"number",className:"wc-input",value:l,disabled:c,step:p.startsWith("INTEGER")?"1":"any",onChange:i=>u(i.target.value)}):p==="DATE"?t("input",{type:"date",className:"wc-input",value:l,disabled:c,onChange:i=>u(i.target.value)}):p==="DATETIME"?t("input",{type:"datetime-local",className:"wc-input",value:l,disabled:c,onChange:i=>u(i.target.value)}):p==="TIME"?t("input",{type:"time",className:"wc-input",value:l,disabled:c,onChange:i=>u(i.target.value)}):t("input",{type:"text",className:"wc-input",value:l,disabled:c,onChange:i=>u(i.target.value)})}var ot=`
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
  border-radius: 0;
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
  border-radius: 0;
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
  border-radius: 0;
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
`;export{at as default};

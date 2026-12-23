/**
 * drawio XML diagrams for the Help / About documentation. Authored
 * in the Makerere palette (navy #002147, gold #FFCC00, soft paper
 * #f5f6f8) so the same XML opens in drawio desktop and drives the
 * project defence slides. Rendered by the {@code <Diagram/>}
 * component via the vendored viewer-static.min.js.
 */

/* ========= Makerere palette tokens ========= */
const MAK_NAVY = '#002147';
const MAK_NAVY_STROKE = '#001024';
const MAK_GOLD = '#FFCC00';
const MAK_GOLD_STROKE = '#806600';
const MAK_WASH = '#e4ecf5';
const MAK_WASH_STROKE = '#2c6693';
const MAK_PAPER = '#ffffff';
const MAK_PAPER_STROKE = '#52627a';
const MAK_GROUP = '#f5f6f8';
const MAK_GROUP_STROKE = '#8b9ab0';
const MAK_GOLD_WASH = '#fff8d6';
const MAK_INK = '#111d2e';
const MAK_MUTED = '#52627a';
const MAK_DANGER = '#8f0808';

/* ========= Reusable style vocabularies ========= */
const S = {
  primary: `rounded=1;fillColor=${MAK_NAVY};strokeColor=${MAK_NAVY_STROKE};fontColor=#ffffff;fontSize=13;fontStyle=1;shadow=1;html=1;whiteSpace=wrap;`,
  gold: `rounded=1;fillColor=${MAK_GOLD};strokeColor=${MAK_GOLD_STROKE};fontColor=${MAK_INK};fontSize=13;fontStyle=1;shadow=1;html=1;whiteSpace=wrap;`,
  wash: `rounded=1;fillColor=${MAK_WASH};strokeColor=${MAK_WASH_STROKE};fontColor=${MAK_INK};fontSize=12;html=1;whiteSpace=wrap;`,
  paper: `rounded=1;fillColor=${MAK_PAPER};strokeColor=${MAK_PAPER_STROKE};fontColor=${MAK_INK};fontSize=12;html=1;whiteSpace=wrap;`,
  group: `rounded=1;fillColor=${MAK_GROUP};strokeColor=${MAK_GROUP_STROKE};dashed=1;fontColor=${MAK_MUTED};fontSize=11;fontStyle=1;verticalAlign=top;align=center;html=1;whiteSpace=wrap;spacingTop=8;letterSpacing=1;`,
  diamond: `rhombus;fillColor=${MAK_GOLD_WASH};strokeColor=${MAK_GOLD_STROKE};fontColor=${MAK_INK};fontSize=12;fontStyle=1;html=1;whiteSpace=wrap;`,
  circle: `ellipse;fillColor=${MAK_NAVY};strokeColor=${MAK_NAVY_STROKE};fontColor=#ffffff;fontSize=11;fontStyle=1;html=1;`,
  envelope: `shape=document;fillColor=${MAK_GOLD_WASH};strokeColor=${MAK_GOLD_STROKE};fontColor=${MAK_INK};fontSize=12;html=1;whiteSpace=wrap;spacingLeft=4;spacingRight=4;verticalAlign=top;align=left;spacingTop=8;`,
  edge: `edgeStyle=orthogonalEdgeStyle;rounded=1;strokeColor=${MAK_MUTED};fontColor=#334561;fontSize=11;html=1;endArrow=block;endFill=1;jettySize=auto;labelBackgroundColor=#ffffff;`,
  edgeGold: `edgeStyle=orthogonalEdgeStyle;rounded=1;strokeColor=${MAK_GOLD_STROKE};strokeWidth=2;fontColor=#334561;fontSize=11;html=1;endArrow=block;endFill=1;jettySize=auto;labelBackgroundColor=#ffffff;`,
  edgeDashed: `edgeStyle=orthogonalEdgeStyle;rounded=1;strokeColor=${MAK_MUTED};fontColor=#334561;fontSize=11;html=1;endArrow=block;endFill=1;dashed=1;jettySize=auto;labelBackgroundColor=#ffffff;`,
  edgeBlocked: `edgeStyle=orthogonalEdgeStyle;rounded=1;strokeColor=${MAK_DANGER};fontColor=${MAK_DANGER};fontSize=11;html=1;endArrow=cross;endFill=0;dashed=1;jettySize=auto;labelBackgroundColor=#ffffff;`,
  state: `rounded=1;arcSize=40;fillColor=${MAK_WASH};strokeColor=${MAK_WASH_STROKE};fontColor=${MAK_INK};fontSize=12;fontStyle=1;html=1;`,
  stateTerm: `ellipse;fillColor=${MAK_INK};strokeColor=${MAK_INK};fontColor=#ffffff;`,
  edgeState: `edgeStyle=orthogonalEdgeStyle;rounded=1;strokeColor=${MAK_WASH_STROKE};fontColor=#334561;fontSize=11;html=1;endArrow=block;endFill=1;jettySize=auto;labelBackgroundColor=#ffffff;`,
  note: `shape=note;fillColor=${MAK_GOLD_WASH};strokeColor=${MAK_GOLD_STROKE};fontColor=${MAK_INK};fontSize=11;fontStyle=2;html=1;whiteSpace=wrap;align=left;verticalAlign=top;spacingLeft=8;spacingTop=6;size=16;`,
};

/* ========= XML authoring helpers ========= */
interface NodeSpec {
  readonly id: string;
  readonly label: string;
  readonly style: string;
  readonly x: number;
  readonly y: number;
  readonly w: number;
  readonly h: number;
  readonly parent?: string;
}

interface EdgeSpec {
  readonly id: string;
  readonly source: string;
  readonly target: string;
  readonly label?: string;
  readonly style?: string;
  readonly parent?: string;
  readonly waypoints?: ReadonlyArray<{ readonly x: number; readonly y: number }>;
}

function esc(s: string): string {
  return s
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

function n(spec: NodeSpec): string {
  const parent = spec.parent ?? '1';
  return `<mxCell id="${spec.id}" value="${esc(spec.label)}" style="${spec.style}" vertex="1" parent="${parent}"><mxGeometry x="${spec.x}" y="${spec.y}" width="${spec.w}" height="${spec.h}" as="geometry"/></mxCell>`;
}

function e(spec: EdgeSpec): string {
  const parent = spec.parent ?? '1';
  const style = spec.style ?? S.edge;
  const label = spec.label ?? '';
  const points = spec.waypoints && spec.waypoints.length > 0
    ? `<Array as="points">${spec.waypoints.map((p) => `<mxPoint x="${p.x}" y="${p.y}"/>`).join('')}</Array>`
    : '';
  return `<mxCell id="${spec.id}" value="${esc(label)}" style="${style}" edge="1" parent="${parent}" source="${spec.source}" target="${spec.target}"><mxGeometry relative="1" as="geometry">${points}</mxGeometry></mxCell>`;
}

function diagram(cells: readonly string[], w = 1100, h = 600): string {
  return `<mxfile host="der.help"><diagram name="d"><mxGraphModel dx="${w}" dy="${h}" grid="0" gridSize="10" guides="1" tooltips="1" connect="0" arrows="1" fold="1" page="0" pageScale="1" pageWidth="${w}" pageHeight="${h}" math="0" shadow="0"><root><mxCell id="0"/><mxCell id="1" parent="0"/>${cells.join('')}</root></mxGraphModel></diagram></mxfile>`;
}

/* ================================================================
 *  DHIS2 INTEGRATION — new diagrams for the data-model topics.
 *  These are the primary ask: how DER contributions flow into
 *  the DHIS2 Aggregate / Event / Tracker shapes.
 * ================================================================ */

/* 1 · DHIS2 Data Model primer — three columns showing the
 *     primitives DER integrates with for each workflow shape. */
/* 1 · DHIS2 Data Model primer — three columns (Aggregate · Event
 *     · Tracker) each with their own top-down chain. The shared
 *     primitives sit in a palette strip at the top; instead of
 *     dashed connectors (which would cross every column) a single
 *     text annotation names the primitives each record carries.
 *     Result: each column has one clean vertical line, the top
 *     palette has none, and the legend tells the rest. */
export const DIAGRAM_DHIS2_DATA_MODEL = diagram([
  /* Shared-primitives palette — no connectors out, read as a legend. */
  n({ id: 'shared', label: 'SHARED PRIMITIVES  ·  referenced by every record below',
     style: S.group, x: 20, y: 20, w: 1060, h: 110 }),
  n({ id: 'ou', label: '<b>Organisation unit</b><br/><i>authoritative tree</i>', style: S.primary, x: 60, y: 60, w: 180, h: 60 }),
  n({ id: 'period', label: '<b>Period</b><br/><i>Daily · Monthly · …</i>', style: S.primary, x: 270, y: 60, w: 180, h: 60 }),
  n({ id: 'user', label: '<b>User</b><br/><i>roles · OU scope</i>', style: S.primary, x: 480, y: 60, w: 180, h: 60 }),
  n({ id: 'metaCoc', label: '<b>Category option combo</b><br/><i>dis-aggregation</i>', style: S.primary, x: 690, y: 60, w: 180, h: 60 }),
  n({ id: 'metaAoc', label: '<b>Attribute option combo</b><br/><i>cross-cutting</i>', style: S.primary, x: 890, y: 60, w: 170, h: 60 }),

  /* Aggregate column — single vertical chain. */
  n({ id: 'aggGroup', label: 'AGGREGATE', style: S.group, x: 20, y: 160, w: 340, h: 440 }),
  n({ id: 'dataSet', label: '<b>Data set</b><br/><i>periodType · OU scope</i>', style: S.gold, x: 60, y: 200, w: 260, h: 60 }),
  n({ id: 'section', label: '<b>Section</b><br/><i>grid layout</i>', style: S.wash, x: 60, y: 290, w: 260, h: 56 }),
  n({ id: 'dataElement', label: '<b>Data element</b><br/><i>valueType</i>', style: S.wash, x: 60, y: 376, w: 260, h: 56 }),
  n({ id: 'dataValue', label: '<b>dataValue</b><br/><i>dataElement · COC · AOC · OU · period · value</i>', style: S.paper, x: 60, y: 462, w: 260, h: 110 }),

  /* Event column — single vertical chain. */
  n({ id: 'evtGroup', label: 'EVENT', style: S.group, x: 380, y: 160, w: 340, h: 440 }),
  n({ id: 'programE', label: '<b>Program</b> (event type)<br/><i>WITHOUT_REGISTRATION</i>', style: S.gold, x: 420, y: 200, w: 260, h: 60 }),
  n({ id: 'programStageE', label: '<b>Program stage</b><br/><i>data elements</i>', style: S.wash, x: 420, y: 290, w: 260, h: 56 }),
  n({ id: 'eventObj', label: '<b>event</b><br/><i>programStage · OU · eventDate · AOC · dataValues[]</i>', style: S.paper, x: 420, y: 376, w: 260, h: 110 }),
  n({ id: 'eventStatus', label: '<b>status</b><br/><i>ACTIVE · COMPLETED · SCHEDULE</i>', style: S.wash, x: 420, y: 516, w: 260, h: 56 }),

  /* Tracker column — single vertical chain. */
  n({ id: 'trkGroup', label: 'TRACKER', style: S.group, x: 740, y: 160, w: 340, h: 440 }),
  n({ id: 'programT', label: '<b>Program</b> (tracker)<br/><i>WITH_REGISTRATION</i>', style: S.gold, x: 780, y: 200, w: 260, h: 60 }),
  n({ id: 'tei', label: '<b>Tracked entity</b><br/><i>+ attributes[]</i>', style: S.wash, x: 780, y: 290, w: 260, h: 56 }),
  n({ id: 'enroll', label: '<b>Enrollment</b><br/><i>enrollmentDate · status</i>', style: S.wash, x: 780, y: 376, w: 260, h: 56 }),
  n({ id: 'stageEvent', label: '<b>programStageEvent</b><br/><i>programStage · eventDate · dataValues[]</i>', style: S.paper, x: 780, y: 462, w: 260, h: 110 }),

  /* Column internals — strict vertical, explicit anchors so the
   * three columns read as three parallel chains. */
  e({ id: 'eDsSec', source: 'dataSet', target: 'section',
     style: `${S.edge}exitX=0.5;exitY=1;exitDx=0;exitDy=0;entryX=0.5;entryY=0;entryDx=0;entryDy=0;` }),
  e({ id: 'eSecDe', source: 'section', target: 'dataElement',
     style: `${S.edge}exitX=0.5;exitY=1;exitDx=0;exitDy=0;entryX=0.5;entryY=0;entryDx=0;entryDy=0;` }),
  e({ id: 'eDeDv', source: 'dataElement', target: 'dataValue',
     style: `${S.edgeGold}exitX=0.5;exitY=1;exitDx=0;exitDy=0;entryX=0.5;entryY=0;entryDx=0;entryDy=0;` }),
  e({ id: 'ePgPs', source: 'programE', target: 'programStageE',
     style: `${S.edge}exitX=0.5;exitY=1;exitDx=0;exitDy=0;entryX=0.5;entryY=0;entryDx=0;entryDy=0;` }),
  e({ id: 'ePsEv', source: 'programStageE', target: 'eventObj',
     style: `${S.edgeGold}exitX=0.5;exitY=1;exitDx=0;exitDy=0;entryX=0.5;entryY=0;entryDx=0;entryDy=0;` }),
  e({ id: 'eEvSt', source: 'eventObj', target: 'eventStatus',
     style: `${S.edge}exitX=0.5;exitY=1;exitDx=0;exitDy=0;entryX=0.5;entryY=0;entryDx=0;entryDy=0;` }),
  e({ id: 'ePtTei', source: 'programT', target: 'tei',
     style: `${S.edge}exitX=0.5;exitY=1;exitDx=0;exitDy=0;entryX=0.5;entryY=0;entryDx=0;entryDy=0;` }),
  e({ id: 'eTeiEn', source: 'tei', target: 'enroll',
     style: `${S.edge}exitX=0.5;exitY=1;exitDx=0;exitDy=0;entryX=0.5;entryY=0;entryDx=0;entryDy=0;` }),
  e({ id: 'eEnSt', source: 'enroll', target: 'stageEvent',
     style: `${S.edgeGold}exitX=0.5;exitY=1;exitDx=0;exitDy=0;entryX=0.5;entryY=0;entryDx=0;entryDy=0;` }),
], 1100, 620);

/* Shared pipeline helper — the three workflow→DHIS2 diagrams all
 * share the same vertical structure (WR → Contributions → Validator
 * → Envelope → POST → Central DHIS2). Each stage sits on the same
 * horizontal centre so the five edges between them are plain
 * vertical arrows with zero crossings. Group connectors replace
 * the old fan-in/fan-out tangle: one line enters the contributions
 * group from WR, one line leaves it to the validator. */
const PIPE_EDGE_DOWN = `exitX=0.5;exitY=1;exitDx=0;exitDy=0;entryX=0.5;entryY=0;entryDx=0;entryDy=0;`;

/* 2 · Workflow → Aggregate — section contributions assemble into
 *     a dataValueSet POSTed to central DHIS2. */
export const DIAGRAM_WORKFLOW_TO_AGGREGATE = diagram([
  n({ id: 'wr', label: '<b>DER Workflow Run</b><br/><i>dataSet · OU · period</i>', style: S.primary, x: 200, y: 20, w: 280, h: 70 }),

  n({ id: 'contribGroup', label: 'SECTION CONTRIBUTIONS', style: S.group, x: 100, y: 120, w: 480, h: 200 }),
  n({ id: 'c1', label: '<b>Section A</b>  ·  <i>clerk</i>', style: S.wash, x: 120, y: 155, w: 440, h: 36 }),
  n({ id: 'c2', label: '<b>Section B</b>  ·  <i>nurse</i>', style: S.wash, x: 120, y: 197, w: 440, h: 36 }),
  n({ id: 'c3', label: '<b>Section C</b>  ·  <i>supervisor</i>', style: S.wash, x: 120, y: 239, w: 440, h: 36 }),
  n({ id: 'c4', label: '<b>Section D</b>  ·  <i>pharmacy</i>', style: S.wash, x: 120, y: 281, w: 440, h: 36 }),

  n({ id: 'val', label: '<b>Progressive validator</b><br/><i>min · max · expression · categoryCombo match</i>', style: S.gold, x: 200, y: 350, w: 280, h: 70 }),

  n({ id: 'env', label: '<b>dataValueSet</b><br/><br/>dataSet: ABC<br/>orgUnit: &lt;ou&gt;<br/>period: 202612<br/>attributeOptionCombo: default<br/><br/>dataValues: [<br/>&nbsp;&nbsp;{ dataElement, categoryOptionCombo,<br/>&nbsp;&nbsp;&nbsp;&nbsp;value, storedBy, lastUpdated },<br/>&nbsp;&nbsp;…<br/>]', style: S.envelope, x: 100, y: 450, w: 480, h: 200 }),

  n({ id: 'api', label: '<b>POST /api/dataValueSets</b><br/><i>importStrategy=CREATE_AND_UPDATE</i>', style: S.wash, x: 100, y: 680, w: 480, h: 60 }),
  n({ id: 'central', label: '<b>Central DHIS2</b>', style: S.primary, x: 200, y: 770, w: 280, h: 60 }),

  /* Five clean vertical edges — one per stage. */
  e({ id: 'eWrC', source: 'wr', target: 'contribGroup', style: `${S.edge}${PIPE_EDGE_DOWN}` }),
  e({ id: 'eCV', source: 'contribGroup', target: 'val', label: 'validate', style: `${S.edge}${PIPE_EDGE_DOWN}` }),
  e({ id: 'eVEnv', source: 'val', target: 'env', label: 'assemble', style: `${S.edgeGold}${PIPE_EDGE_DOWN}` }),
  e({ id: 'eEnvApi', source: 'env', target: 'api', style: `${S.edge}${PIPE_EDGE_DOWN}` }),
  e({ id: 'eApiCentral', source: 'api', target: 'central', label: 'HTTPS', style: `${S.edgeGold}${PIPE_EDGE_DOWN}` }),
], 680, 850);

/* 3 · Workflow → Event — step contributions assemble into one
 *     programme event POSTed via /api/tracker (event shape). */
export const DIAGRAM_WORKFLOW_TO_EVENT = diagram([
  n({ id: 'wr', label: '<b>DER Workflow Run</b><br/><i>program · programStage · OU</i>', style: S.primary, x: 200, y: 20, w: 280, h: 70 }),

  n({ id: 'contribGroup', label: 'STEP CONTRIBUTIONS', style: S.group, x: 100, y: 120, w: 480, h: 160 }),
  n({ id: 'c1', label: '<b>Step 1 · clerk</b>  —  <i>demographics data elements</i>', style: S.wash, x: 120, y: 155, w: 440, h: 36 }),
  n({ id: 'c2', label: '<b>Step 2 · nurse</b>  —  <i>measurement data elements</i>', style: S.wash, x: 120, y: 197, w: 440, h: 36 }),
  n({ id: 'c3', label: '<b>Step 3 · supervisor</b>  —  <i>mark complete</i>', style: S.wash, x: 120, y: 239, w: 440, h: 36 }),

  n({ id: 'val', label: '<b>Program rule engine</b><br/><i>skipLogic · errorOnComplete · dataElement scope check</i>', style: S.gold, x: 200, y: 310, w: 280, h: 70 }),

  n({ id: 'env', label: '<b>event</b><br/><br/>program: &lt;id&gt;<br/>programStage: &lt;id&gt;<br/>orgUnit: &lt;ou&gt;<br/>eventDate: 2026-12-17<br/>attributeOptionCombo: default<br/>status: COMPLETED<br/><br/>dataValues: [<br/>&nbsp;&nbsp;{ dataElement, value, providedElsewhere },<br/>&nbsp;&nbsp;…<br/>]', style: S.envelope, x: 100, y: 410, w: 480, h: 220 }),

  n({ id: 'api', label: '<b>POST /api/tracker</b><br/><i>bundle: {{ events: [&lt;event&gt;] }}</i>', style: S.wash, x: 100, y: 660, w: 480, h: 60 }),
  n({ id: 'central', label: '<b>Central DHIS2</b>', style: S.primary, x: 200, y: 750, w: 280, h: 60 }),

  e({ id: 'eWrC', source: 'wr', target: 'contribGroup', style: `${S.edge}${PIPE_EDGE_DOWN}` }),
  e({ id: 'eCV', source: 'contribGroup', target: 'val', label: 'validate', style: `${S.edge}${PIPE_EDGE_DOWN}` }),
  e({ id: 'eVEnv', source: 'val', target: 'env', label: 'assemble', style: `${S.edgeGold}${PIPE_EDGE_DOWN}` }),
  e({ id: 'eEnvApi', source: 'env', target: 'api', style: `${S.edge}${PIPE_EDGE_DOWN}` }),
  e({ id: 'eApiCentral', source: 'api', target: 'central', label: 'HTTPS', style: `${S.edgeGold}${PIPE_EDGE_DOWN}` }),
], 680, 830);

/* 4 · Workflow → Tracker — contributions assemble into a nested
 *     TEI / enrollment / programStageEvent cascade. */
export const DIAGRAM_WORKFLOW_TO_TRACKER = diagram([
  n({ id: 'wr', label: '<b>DER Workflow Run</b><br/><i>program · OU · trackedEntityType</i>', style: S.primary, x: 200, y: 20, w: 280, h: 70 }),

  n({ id: 'contribGroup', label: 'CONTRIBUTIONS OVER TIME', style: S.group, x: 100, y: 120, w: 480, h: 240 }),
  n({ id: 'c1', label: '<b>TEI attributes</b>  —  <i>receptionist · enrol day</i>', style: S.wash, x: 120, y: 155, w: 440, h: 36 }),
  n({ id: 'c2', label: '<b>Enrollment</b>  —  <i>enrolment coordinator</i>', style: S.wash, x: 120, y: 197, w: 440, h: 36 }),
  n({ id: 'c3', label: '<b>Stage 1 event</b>  —  <i>clinician · visit 1</i>', style: S.wash, x: 120, y: 239, w: 440, h: 36 }),
  n({ id: 'c4', label: '<b>Stage 2 event</b>  —  <i>clinician · visit 2</i>', style: S.wash, x: 120, y: 281, w: 440, h: 36 }),
  n({ id: 'c5', label: '<b>Stage 3 event</b>  —  <i>clinician · visit 3</i>', style: S.wash, x: 120, y: 323, w: 440, h: 36 }),

  n({ id: 'val', label: '<b>Validator</b><br/><i>program rules · attribute uniqueness · stage repeatable</i>', style: S.gold, x: 200, y: 390, w: 280, h: 70 }),

  n({ id: 'env', label: '<b>Tracker bundle</b><br/><br/>trackedEntities: [{<br/>&nbsp;&nbsp;trackedEntityType, orgUnit,<br/>&nbsp;&nbsp;attributes: [...],<br/>&nbsp;&nbsp;enrollments: [{<br/>&nbsp;&nbsp;&nbsp;&nbsp;program, enrollmentDate, status,<br/>&nbsp;&nbsp;&nbsp;&nbsp;events: [<br/>&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;{ programStage, eventDate, dataValues[] },<br/>&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;…<br/>&nbsp;&nbsp;&nbsp;&nbsp;]<br/>&nbsp;&nbsp;}]<br/>}]', style: S.envelope, x: 100, y: 490, w: 480, h: 260 }),

  n({ id: 'api', label: '<b>POST /api/tracker</b><br/><i>importStrategy=CREATE_AND_UPDATE · atomicMode=OBJECT</i>', style: S.wash, x: 100, y: 780, w: 480, h: 60 }),
  n({ id: 'central', label: '<b>Central DHIS2</b>', style: S.primary, x: 200, y: 870, w: 280, h: 60 }),

  e({ id: 'eWrC', source: 'wr', target: 'contribGroup', style: `${S.edge}${PIPE_EDGE_DOWN}` }),
  e({ id: 'eCV', source: 'contribGroup', target: 'val', label: 'validate', style: `${S.edge}${PIPE_EDGE_DOWN}` }),
  e({ id: 'eVEnv', source: 'val', target: 'env', label: 'assemble', style: `${S.edgeGold}${PIPE_EDGE_DOWN}` }),
  e({ id: 'eEnvApi', source: 'env', target: 'api', style: `${S.edge}${PIPE_EDGE_DOWN}` }),
  e({ id: 'eApiCentral', source: 'api', target: 'central', label: 'HTTPS', style: `${S.edgeGold}${PIPE_EDGE_DOWN}` }),
], 680, 950);

/* ================================================================
 *  EXISTING DIAGRAMS — drawio equivalents of the Mermaid originals.
 *  Same information, Makerere palette, drawio aesthetic.
 * ================================================================ */

/* Shared vertical-hierarchy layout for site-topology diagrams:
 *   Central DHIS2 (top)  →  DER Server (middle)  →  DER Clients (bottom row)
 *   Peer edges run horizontally between adjacent clients. Entry/exit
 *   anchors are explicit so all four upward edges meet DER Server at
 *   distinct points and nothing overlaps.
 */
export const DIAGRAM_SITE_ARCHITECTURE = diagram([
  n({ id: 'central', label: '<b>Central DHIS2</b><br/><i>authoritative · Web API</i>', style: S.gold, x: 300, y: 20, w: 300, h: 70 }),
  n({ id: 'site', label: 'ORGANISATIONAL SITE', style: S.group, x: 20, y: 130, w: 860, h: 400 }),
  n({ id: 'server', label: '<b>DER Server</b><br/><i>journal · workflow engine</i><br/><i>conflict mgmt · auth</i>', style: S.primary, x: 330, y: 170, w: 240, h: 100 }),
  n({ id: 'cA', label: '<b>DER Client</b><br/><i>clerk</i>', style: S.wash, x: 70, y: 340, w: 200, h: 90 }),
  n({ id: 'cB', label: '<b>DER Client</b><br/><i>nurse</i>', style: S.wash, x: 350, y: 340, w: 200, h: 90 }),
  n({ id: 'cC', label: '<b>DER Client</b><br/><i>supervisor</i>', style: S.wash, x: 630, y: 340, w: 200, h: 90 }),

  /* Sync edge — DER Server → Central DHIS2 (upward, gold). */
  e({ id: 'eSC', source: 'server', target: 'central', label: 'sync',
     style: `${S.edgeGold}exitX=0.5;exitY=0;exitDx=0;exitDy=0;entryX=0.5;entryY=1;entryDx=0;entryDy=0;` }),

  /* Clients → Server — distinct entry points on server bottom
   * so three upward arrows never merge or overlap. */
  e({ id: 'eAS', source: 'cA', target: 'server',
     style: `${S.edge}exitX=0.5;exitY=0;exitDx=0;exitDy=0;entryX=0.15;entryY=1;entryDx=0;entryDy=0;` }),
  e({ id: 'eBS', source: 'cB', target: 'server',
     style: `${S.edge}exitX=0.5;exitY=0;exitDx=0;exitDy=0;entryX=0.5;entryY=1;entryDx=0;entryDy=0;` }),
  e({ id: 'eCS', source: 'cC', target: 'server',
     style: `${S.edge}exitX=0.5;exitY=0;exitDx=0;exitDy=0;entryX=0.85;entryY=1;entryDx=0;entryDy=0;` }),

  /* Peer edges — horizontal between adjacent clients. */
  e({ id: 'ePeerAB', source: 'cA', target: 'cB', label: 'peer',
     style: `${S.edgeDashed}exitX=1;exitY=0.5;exitDx=0;exitDy=0;entryX=0;entryY=0.5;entryDx=0;entryDy=0;startArrow=classic;startFill=1;` }),
  e({ id: 'ePeerBC', source: 'cB', target: 'cC', label: 'peer',
     style: `${S.edgeDashed}exitX=1;exitY=0.5;exitDx=0;exitDy=0;entryX=0;entryY=0.5;entryDx=0;entryDy=0;startArrow=classic;startFill=1;` }),
], 900, 560);

export const DIAGRAM_OPERATION_FLOW = diagram([
  /* Two adjacent zones with equal vertical weighting; three evenly
   * spaced site nodes on top row, forward arrow on top, dashed
   * outcome arrow on bottom row — so the two directions never
   * collide. */
  n({ id: 'site', label: 'AT THE SITE', style: S.group, x: 20, y: 40, w: 720, h: 320 }),
  n({ id: 'capture', label: '<b>Capture</b><br/><i>DER Client</i>', style: S.wash, x: 50, y: 140, w: 190, h: 72 }),
  n({ id: 'journal', label: '<b>Operation journal</b><br/><i>DER Server · durable</i>', style: S.primary, x: 275, y: 140, w: 210, h: 72 }),
  n({ id: 'outbox', label: '<b>Outbox</b><br/><i>instant / batched drain</i>', style: S.wash, x: 520, y: 140, w: 190, h: 72 }),

  n({ id: 'up', label: 'UPSTREAM', style: S.group, x: 780, y: 40, w: 260, h: 320 }),
  n({ id: 'central', label: '<b>Central DHIS2</b><br/><i>Web API · authoritative</i>', style: S.gold, x: 810, y: 140, w: 200, h: 72 }),

  /* Captions that anchor the two rows; keep the top half for
   * forward flow and the bottom half for return outcomes. */
  n({ id: 'rowFwd', label: '<i>forward flow — durable at every hop</i>', style: `text;html=1;fontSize=11;fontColor=${MAK_MUTED};align=center;`, x: 230, y: 108, w: 300, h: 20 }),
  n({ id: 'rowBack', label: '<i>return outcome — accepted · rejected · pending · review</i>', style: `text;html=1;fontSize=11;fontColor=${MAK_MUTED};align=center;`, x: 210, y: 260, w: 460, h: 20 }),

  /* Forward chain on the top row. */
  e({ id: 'eCapJ', source: 'capture', target: 'journal' }),
  e({ id: 'eJOut', source: 'journal', target: 'outbox' }),
  e({ id: 'eOutC', source: 'outbox', target: 'central', label: 'POST', style: S.edgeGold }),

  /* Outcome edge routed through the lower half via an explicit
   * waypoint so it never crosses the forward arrows. */
  n({ id: 'bendA', label: '', style: 'shape=mxgraph.general.endstate;fillColor=#ffffff;strokeColor=#ffffff;opacity=0;', x: 905, y: 290, w: 1, h: 1 }),
  n({ id: 'bendB', label: '', style: 'shape=mxgraph.general.endstate;fillColor=#ffffff;strokeColor=#ffffff;opacity=0;', x: 380, y: 290, w: 1, h: 1 }),
  e({ id: 'eCB1', source: 'central', target: 'bendA', style: S.edgeDashed }),
  e({ id: 'eCB2', source: 'bendA', target: 'bendB', label: 'outcome', style: S.edgeDashed }),
  e({ id: 'eCB3', source: 'bendB', target: 'journal', style: S.edgeDashed }),
], 1060, 400);

export const DIAGRAM_WORKFLOW_CONTRIBUTION = diagram([
  n({ id: 's', label: 'Start', style: S.circle, x: 40, y: 80, w: 60, h: 60 }),
  n({ id: 's1', label: 'Step 1 · clerk<br/><i>demographics</i>', style: S.wash, x: 140, y: 80, w: 170, h: 60 }),
  n({ id: 's2', label: 'Step 2 · nurse<br/><i>measurements</i>', style: S.wash, x: 350, y: 80, w: 170, h: 60 }),
  n({ id: 's3', label: 'Step 3 · supervisor<br/><i>approve</i>', style: S.wash, x: 560, y: 80, w: 170, h: 60 }),
  n({ id: 'g', label: 'Assemble', style: S.diamond, x: 770, y: 80, w: 110, h: 60 }),
  n({ id: 'out', label: '<b>Assembled DHIS2 record</b><br/><i>dataValueSet · event · enrolment</i>', style: S.gold, x: 920, y: 80, w: 220, h: 60 }),
  e({ id: 'e1', source: 's', target: 's1' }),
  e({ id: 'e2', source: 's1', target: 's2' }),
  e({ id: 'e3', source: 's2', target: 's3' }),
  e({ id: 'e4', source: 's3', target: 'g' }),
  e({ id: 'e5', source: 'g', target: 'out', style: S.edgeGold }),
], 1180, 200);

/* Client-to-client mesh when DER Server is completely OFF.
 * Follows the shared Central → Server → Clients hierarchy so the
 * three topology diagrams read as one story. Server and Central
 * are both greyed/unreachable; the clients row along the bottom
 * sustains distributed workflows over DPP/1 peer links. */
export const DIAGRAM_PEER_P2P_TRANSPORT = diagram([
  n({ id: 'central', label: '<b>Central DHIS2</b><br/><i>unreachable</i>',
     style: `rounded=1;fillColor=#ffffff;strokeColor=${MAK_DANGER};fontColor=${MAK_DANGER};fontStyle=5;fontSize=12;html=1;whiteSpace=wrap;dashed=1;dashPattern=6 3;`,
     x: 300, y: 20, w: 300, h: 70 }),
  n({ id: 'site', label: 'ORGANISATIONAL SITE  ·  LAN (mDNS / DNS-SD)', style: S.group, x: 20, y: 130, w: 860, h: 510 }),
  n({ id: 'server', label: '<b>DER Server — OFF</b><br/><i>no journal · no routing · no reconciliation</i>',
     style: `rounded=1;fillColor=#ededed;strokeColor=${MAK_DANGER};fontColor=${MAK_DANGER};fontStyle=5;fontSize=12;dashed=1;dashPattern=6 3;html=1;whiteSpace=wrap;`,
     x: 310, y: 170, w: 280, h: 90 }),

  n({ id: 'cA', label: '<b>DER Client — clerk</b><br/><br/><b>Workspace</b><br/>• workflow runs<br/>• local drafts<br/>• queued ops<br/>• peer vault keys',
     style: `${S.wash}verticalAlign=top;align=left;spacingLeft=12;spacingTop=10;`, x: 40, y: 330, w: 200, h: 200 }),
  n({ id: 'cB', label: '<b>DER Client — nurse</b><br/><br/><b>Workspace</b><br/>• workflow runs<br/>• local drafts<br/>• queued ops<br/>• peer vault keys',
     style: `${S.wash}verticalAlign=top;align=left;spacingLeft=12;spacingTop=10;`, x: 350, y: 330, w: 200, h: 200 }),
  n({ id: 'cC', label: '<b>DER Client — supervisor</b><br/><br/><b>Workspace</b><br/>• workflow runs<br/>• local drafts<br/>• queued ops<br/>• peer vault keys',
     style: `${S.wash}verticalAlign=top;align=left;spacingLeft=12;spacingTop=10;`, x: 660, y: 330, w: 200, h: 200 }),

  /* Group-level note that reads "DPP/1 peer links" so each edge
   * only needs the short stream name as its label. */
  n({ id: 'dppNote', label: '<b>DPP/1 peer links</b> &nbsp;·&nbsp; session-key signed · mDNS-discovered',
     style: `text;html=1;fontSize=11;fontColor=${MAK_MUTED};align=center;`, x: 260, y: 570, w: 380, h: 20 }),

  /* Blocked uplinks — server to central, and the middle client
   * to the server to signal clients can't post upstream. */
  e({ id: 'eSC', source: 'server', target: 'central',
     style: `${S.edgeBlocked}exitX=0.5;exitY=0;exitDx=0;exitDy=0;entryX=0.5;entryY=1;entryDx=0;entryDy=0;` }),
  e({ id: 'eBS', source: 'cB', target: 'server',
     style: `${S.edgeBlocked}exitX=0.5;exitY=0;exitDx=0;exitDy=0;entryX=0.5;entryY=1;entryDx=0;entryDy=0;` }),

  /* Three replicator streams — one per peer edge, short labels
   * sized to fit the 110px gap between client boxes. */
  e({ id: 'eAB', source: 'cA', target: 'cB', label: 'journal ops',
     style: `${S.edgeGold}exitX=1;exitY=0.5;exitDx=0;exitDy=0;entryX=0;entryY=0.5;entryDx=0;entryDy=0;startArrow=classic;startFill=1;` }),
  e({ id: 'eBC', source: 'cB', target: 'cC', label: 'metadata Δ',
     style: `${S.edgeGold}exitX=1;exitY=0.5;exitDx=0;exitDy=0;entryX=0;entryY=0.5;entryDx=0;entryDy=0;startArrow=classic;startFill=1;` }),
  /* clerk ↔ supervisor — arc below carrying workflow handoff. */
  e({ id: 'eAC', source: 'cA', target: 'cC', label: 'workflow handoff',
     style: `${S.edgeGold}edgeStyle=orthogonalEdgeStyle;exitX=0.5;exitY=1;exitDx=0;exitDy=0;entryX=0.5;entryY=1;entryDx=0;entryDy=0;startArrow=classic;startFill=1;`,
     waypoints: [{ x: 140, y: 600 }, { x: 760, y: 600 }] }),
], 900, 640);

export const DIAGRAM_PEER_FALLBACK = diagram([
  n({ id: 'central', label: '<b>Central DHIS2</b><br/><i>unreachable</i>',
     style: `rounded=1;fillColor=#ffffff;strokeColor=${MAK_DANGER};fontColor=${MAK_DANGER};fontStyle=5;fontSize=12;html=1;whiteSpace=wrap;dashed=1;dashPattern=6 3;`,
     x: 300, y: 20, w: 300, h: 70 }),
  n({ id: 'site', label: 'ORGANISATIONAL SITE', style: S.group, x: 20, y: 130, w: 860, h: 400 }),
  n({ id: 'server', label: '<b>DER Server</b><br/><i>unreachable</i>',
     style: `rounded=1;fillColor=#ffffff;strokeColor=${MAK_DANGER};fontColor=${MAK_DANGER};fontStyle=5;fontSize=12;html=1;whiteSpace=wrap;dashed=1;dashPattern=6 3;`,
     x: 330, y: 170, w: 240, h: 100 }),
  n({ id: 'cA', label: '<b>DER Client</b><br/><i>clerk</i>', style: S.wash, x: 70, y: 340, w: 200, h: 90 }),
  n({ id: 'cB', label: '<b>DER Client</b><br/><i>nurse</i>', style: S.wash, x: 350, y: 340, w: 200, h: 90 }),
  n({ id: 'cC', label: '<b>DER Client</b><br/><i>supervisor</i>', style: S.wash, x: 630, y: 340, w: 200, h: 90 }),

  /* Blocked upstream path. */
  e({ id: 'eSC', source: 'server', target: 'central',
     style: `${S.edgeBlocked}exitX=0.5;exitY=0;exitDx=0;exitDy=0;entryX=0.5;entryY=1;entryDx=0;entryDy=0;` }),
  e({ id: 'eAS', source: 'cA', target: 'server',
     style: `${S.edgeBlocked}exitX=0.5;exitY=0;exitDx=0;exitDy=0;entryX=0.15;entryY=1;entryDx=0;entryDy=0;` }),
  e({ id: 'eBS', source: 'cB', target: 'server',
     style: `${S.edgeBlocked}exitX=0.5;exitY=0;exitDx=0;exitDy=0;entryX=0.5;entryY=1;entryDx=0;entryDy=0;` }),
  e({ id: 'eCS', source: 'cC', target: 'server',
     style: `${S.edgeBlocked}exitX=0.5;exitY=0;exitDx=0;exitDy=0;entryX=0.85;entryY=1;entryDx=0;entryDy=0;` }),

  /* Peer mesh — active during server outage. */
  e({ id: 'eAB', source: 'cA', target: 'cB', label: 'peer',
     style: `${S.edgeGold}exitX=1;exitY=0.5;exitDx=0;exitDy=0;entryX=0;entryY=0.5;entryDx=0;entryDy=0;startArrow=classic;startFill=1;` }),
  e({ id: 'eBC', source: 'cB', target: 'cC', label: 'peer',
     style: `${S.edgeGold}exitX=1;exitY=0.5;exitDx=0;exitDy=0;entryX=0;entryY=0.5;entryDx=0;entryDy=0;startArrow=classic;startFill=1;` }),
  /* clerk ↔ supervisor — arc below, uses waypoint so it never
   * crosses the middle client. */
  e({ id: 'eAC', source: 'cA', target: 'cC', label: 'peer',
     style: `${S.edgeGold}edgeStyle=orthogonalEdgeStyle;exitX=0.5;exitY=1;exitDx=0;exitDy=0;entryX=0.5;entryY=1;entryDx=0;entryDy=0;startArrow=classic;startFill=1;`,
     waypoints: [{ x: 170, y: 490 }, { x: 730, y: 490 }] }),
], 900, 560);

export const DIAGRAM_DEVICE_LIFECYCLE = diagram([
  n({ id: 'start', label: '', style: S.stateTerm, x: 40, y: 140, w: 28, h: 28 }),
  n({ id: 'pending', label: 'PENDING', style: S.state, x: 120, y: 130, w: 130, h: 50 }),
  n({ id: 'approved', label: 'APPROVED', style: S.state, x: 320, y: 60, w: 130, h: 50 }),
  n({ id: 'suspended', label: 'SUSPENDED', style: S.state, x: 320, y: 220, w: 130, h: 50 }),
  n({ id: 'revoked', label: 'REVOKED', style: `${S.state}fillColor=#fbe3e3;strokeColor=${MAK_DANGER};fontColor=${MAK_DANGER};`, x: 540, y: 140, w: 130, h: 50 }),
  n({ id: 'end', label: '', style: `${S.stateTerm}fillColor=#ffffff;strokeColor=${MAK_INK};`, x: 740, y: 148, w: 28, h: 28 }),
  n({ id: 'note', label: 'Terminal — cannot<br/>return to any other state', style: S.note, x: 540, y: 220, w: 220, h: 56 }),
  e({ id: 'e1', source: 'start', target: 'pending', label: 'enrol', style: S.edgeState }),
  e({ id: 'e2', source: 'pending', target: 'approved', label: 'approve', style: S.edgeState }),
  e({ id: 'e3', source: 'approved', target: 'suspended', label: 'suspend', style: S.edgeState }),
  e({ id: 'e4', source: 'suspended', target: 'approved', label: 'approve', style: S.edgeState }),
  e({ id: 'e5', source: 'pending', target: 'revoked', label: 'revoke', style: S.edgeState }),
  e({ id: 'e6', source: 'approved', target: 'revoked', label: 'revoke', style: S.edgeState }),
  e({ id: 'e7', source: 'suspended', target: 'revoked', label: 'revoke', style: S.edgeState }),
  e({ id: 'e8', source: 'revoked', target: 'end', style: S.edgeState }),
], 820, 320);

export const DIAGRAM_WORKFLOW_RUN_STATES = diagram([
  n({ id: 'start', label: '', style: S.stateTerm, x: 40, y: 140, w: 28, h: 28 }),
  n({ id: 'open', label: 'OPEN', style: S.state, x: 120, y: 130, w: 110, h: 50 }),
  n({ id: 'awaiting', label: 'AWAITING', style: S.state, x: 300, y: 130, w: 130, h: 50 }),
  n({ id: 'completed', label: 'COMPLETED', style: `${S.state}fillColor=#e4f0da;strokeColor=#375a1a;fontColor=#1f330b;`, x: 520, y: 60, w: 130, h: 50 }),
  n({ id: 'rejected', label: 'REJECTED', style: `${S.state}fillColor=#fbe3e3;strokeColor=${MAK_DANGER};fontColor=${MAK_DANGER};`, x: 520, y: 220, w: 130, h: 50 }),
  n({ id: 'end1', label: '', style: `${S.stateTerm}fillColor=#ffffff;strokeColor=${MAK_INK};`, x: 720, y: 68, w: 28, h: 28 }),
  n({ id: 'end2', label: '', style: `${S.stateTerm}fillColor=#ffffff;strokeColor=${MAK_INK};`, x: 720, y: 228, w: 28, h: 28 }),
  n({ id: 'note', label: 'blocking_reason is orthogonal to state —<br/>AWAITING + DEVICE_REVOKED shows as<br/>"Needs reassignment"', style: S.note, x: 300, y: 220, w: 300, h: 70 }),
  e({ id: 'e1', source: 'start', target: 'open', label: 'start', style: S.edgeState }),
  e({ id: 'e2', source: 'open', target: 'awaiting', label: 'first contribution', style: S.edgeState }),
  e({ id: 'e3', source: 'awaiting', target: 'completed', label: 'all steps', style: S.edgeState }),
  e({ id: 'e4', source: 'awaiting', target: 'rejected', label: 'approver rejects', style: S.edgeState }),
  e({ id: 'e5', source: 'completed', target: 'end1', style: S.edgeState }),
  e({ id: 'e6', source: 'rejected', target: 'end2', style: S.edgeState }),
], 820, 320);

export const DIAGRAM_STORAGE_TIERS = diagram([
  n({ id: 'decide', label: 'pickTier()', style: S.diamond, x: 60, y: 130, w: 140, h: 70 }),
  n({ id: 'opfs', label: '<b>OPFS</b><br/><i>preferred · persistent</i>', style: S.primary, x: 280, y: 40, w: 200, h: 60 }),
  n({ id: 'idb', label: '<b>IndexedDB</b><br/><i>fallback · may evict</i>', style: S.wash, x: 280, y: 140, w: 200, h: 60 }),
  n({ id: 'mem', label: '<b>in-memory</b><br/><i>volatile · tab-scoped</i>', style: S.paper, x: 280, y: 240, w: 200, h: 60 }),
  n({ id: 'vault', label: '<b>DER Vault folder</b><br/><i>OS-folder overlay</i>', style: S.gold, x: 560, y: 90, w: 220, h: 60 }),
  e({ id: 'e1', source: 'decide', target: 'opfs' }),
  e({ id: 'e2', source: 'decide', target: 'idb' }),
  e({ id: 'e3', source: 'opfs', target: 'idb', label: 'fallback', style: S.edgeDashed }),
  e({ id: 'e4', source: 'idb', target: 'mem', label: 'fallback', style: S.edgeDashed }),
  e({ id: 'e5', source: 'vault', target: 'opfs', label: 'overlay', style: S.edgeGold }),
  e({ id: 'e6', source: 'vault', target: 'idb', label: 'overlay', style: S.edgeGold }),
], 820, 340);

/* Problem statement — four causes → central (unavailable) →
 * blocked edge → site processes → service disrupted. Edges run
 * through the group containers so all four causes, all four
 * processes feed a single bus, keeping the horizontal flow clean
 * with just three cross-cutting arrows and zero line overlap. */
export const DIAGRAM_PROBLEM_STATEMENT = diagram([
  n({ id: 'fail', label: 'CAUSES', style: S.group, x: 20, y: 30, w: 200, h: 320 }),
  n({ id: 'n', label: '<b>Network</b><br/><i>failure</i>', style: S.paper, x: 50, y: 80, w: 140, h: 50 }),
  n({ id: 's', label: '<b>Server</b><br/><i>failure</i>', style: S.paper, x: 50, y: 150, w: 140, h: 50 }),
  n({ id: 'a', label: '<b>Application</b><br/><i>failure</i>', style: S.paper, x: 50, y: 220, w: 140, h: 50 }),
  n({ id: 'db', label: '<b>Database</b><br/><i>failure</i>', style: S.paper, x: 50, y: 290, w: 140, h: 50 }),

  n({ id: 'central', label: '<b>Central information system</b><br/><i>unavailable</i>',
     style: `${S.primary}fillColor=${MAK_DANGER};strokeColor=#600000;`, x: 280, y: 160, w: 240, h: 70 }),

  n({ id: 'proc', label: 'PROCESSES AT THE SITE', style: S.group, x: 580, y: 30, w: 200, h: 320 }),
  n({ id: 'pa', label: 'Process A', style: S.wash, x: 610, y: 80, w: 140, h: 50 }),
  n({ id: 'pb', label: 'Process B', style: S.wash, x: 610, y: 150, w: 140, h: 50 }),
  n({ id: 'pc', label: 'Process C', style: S.wash, x: 610, y: 220, w: 140, h: 50 }),
  n({ id: 'pd', label: 'Process D', style: S.wash, x: 610, y: 290, w: 140, h: 50 }),

  n({ id: 'out', label: '<b>Service disrupted</b><br/><i>data unavailable · outcomes at risk</i>',
     style: S.gold, x: 830, y: 160, w: 240, h: 70 }),

  /* Three horizontal bus-bar edges — one per transition. */
  e({ id: 'eCausesCentral', source: 'fail', target: 'central',
     style: `${S.edge}exitX=1;exitY=0.5;exitDx=0;exitDy=0;entryX=0;entryY=0.5;entryDx=0;entryDy=0;` }),
  e({ id: 'eCentralProc', source: 'central', target: 'proc', label: 'blocked',
     style: `${S.edgeBlocked}exitX=1;exitY=0.5;exitDx=0;exitDy=0;entryX=0;entryY=0.5;entryDx=0;entryDy=0;` }),
  e({ id: 'eProcOut', source: 'proc', target: 'out', label: 'disrupted',
     style: `${S.edgeDashed}exitX=1;exitY=0.5;exitDx=0;exitDy=0;entryX=0;entryY=0.5;entryDx=0;entryDy=0;` }),
], 1100, 400);

/* Side-by-side comparison. Both panels share the same vertical
 * structure — Central (top) · (middle layer only on the right) ·
 * Devices (bottom row) — so the single visual difference between
 * the two is the DER runtime in the middle of the right panel and
 * the working links out of it. Lines are routed through explicit
 * anchors so no edge shares a segment with another. */
export const DIAGRAM_SITE_VS_ISOLATED = diagram([
  /* ───────── LEFT  ·  isolated device-level offline ───────── */
  n({ id: 'iso', label: 'ISOLATED  ·  DEVICE-LEVEL OFFLINE', style: S.group, x: 20, y: 20, w: 520, h: 420 }),
  n({ id: 'iso_c', label: '<b>Central system</b><br/><i>WAN required</i>', style: S.gold, x: 170, y: 60, w: 220, h: 60 }),
  n({ id: 'iso_a', label: '<b>Device A</b><br/><i>local data only</i>', style: S.wash, x: 50, y: 230, w: 140, h: 80 }),
  n({ id: 'iso_b', label: '<b>Device B</b><br/><i>local data only</i>', style: S.wash, x: 210, y: 230, w: 140, h: 80 }),
  n({ id: 'iso_d', label: '<b>Device C</b><br/><i>local data only</i>', style: S.wash, x: 370, y: 230, w: 140, h: 80 }),
  n({ id: 'iso_cap', label: '<i>Each device waits alone — no site-level collaboration</i>',
     style: `text;html=1;fontSize=11;fontColor=${MAK_DANGER};align=center;fontStyle=2;`,
     x: 60, y: 380, w: 440, h: 20 }),

  /* Three blocked device→central edges — distinct entry anchors
   * on the central bottom so arrows never share a vertical. */
  e({ id: 'iso_eA', source: 'iso_a', target: 'iso_c',
     style: `${S.edgeBlocked}exitX=0.5;exitY=0;exitDx=0;exitDy=0;entryX=0.15;entryY=1;entryDx=0;entryDy=0;` }),
  e({ id: 'iso_eB', source: 'iso_b', target: 'iso_c', label: 'unreachable',
     style: `${S.edgeBlocked}exitX=0.5;exitY=0;exitDx=0;exitDy=0;entryX=0.5;entryY=1;entryDx=0;entryDy=0;` }),
  e({ id: 'iso_eC', source: 'iso_d', target: 'iso_c',
     style: `${S.edgeBlocked}exitX=0.5;exitY=0;exitDx=0;exitDy=0;entryX=0.85;entryY=1;entryDx=0;entryDy=0;` }),

  /* ───────── RIGHT  ·  shared site-level offline (DER) ───────── */
  n({ id: 'site', label: 'SHARED  ·  SITE-LEVEL OFFLINE  (DER)', style: S.group, x: 580, y: 20, w: 520, h: 420 }),
  n({ id: 'site_c', label: '<b>Central system</b><br/><i>WAN unavailable</i>', style: S.gold, x: 730, y: 60, w: 220, h: 60 }),
  n({ id: 'der', label: '<b>DER</b><br/><i>shared local runtime</i>', style: S.primary, x: 730, y: 160, w: 220, h: 70 }),
  n({ id: 'site_a', label: '<b>Device A</b>', style: S.wash, x: 610, y: 280, w: 140, h: 70 }),
  n({ id: 'site_b', label: '<b>Device B</b>', style: S.wash, x: 770, y: 280, w: 140, h: 70 }),
  n({ id: 'site_d', label: '<b>Device C</b>', style: S.wash, x: 930, y: 280, w: 140, h: 70 }),
  n({ id: 'site_cap', label: '<i>Devices continue capturing and collaborating through DER</i>',
     style: `text;html=1;fontSize=11;fontColor=${MAK_MUTED};align=center;fontStyle=2;`,
     x: 620, y: 380, w: 440, h: 20 }),

  /* DER → central is blocked (WAN down). */
  e({ id: 'site_eDC', source: 'der', target: 'site_c', label: 'unreachable',
     style: `${S.edgeBlocked}exitX=0.5;exitY=0;exitDx=0;exitDy=0;entryX=0.5;entryY=1;entryDx=0;entryDy=0;` }),

  /* DER ↔ devices — working links, distinct exit anchors on DER
   * bottom so three downward arrows read as three branches, not
   * one merged bundle. */
  e({ id: 'site_eA', source: 'der', target: 'site_a',
     style: `${S.edge}exitX=0.2;exitY=1;exitDx=0;exitDy=0;entryX=0.5;entryY=0;entryDx=0;entryDy=0;startArrow=classic;startFill=1;` }),
  e({ id: 'site_eB', source: 'der', target: 'site_b',
     style: `${S.edge}exitX=0.5;exitY=1;exitDx=0;exitDy=0;entryX=0.5;entryY=0;entryDx=0;entryDy=0;startArrow=classic;startFill=1;` }),
  e({ id: 'site_eD', source: 'der', target: 'site_d',
     style: `${S.edge}exitX=0.8;exitY=1;exitDx=0;exitDy=0;entryX=0.5;entryY=0;entryDx=0;entryDy=0;startArrow=classic;startFill=1;` }),
], 1120, 460);

export const DIAGRAM_DER_OPERATIONAL_MODES = diagram([
  n({ id: 'g1', label: 'NORMAL OPERATION', style: S.group, x: 20, y: 20, w: 320, h: 320 }),
  n({ id: 'n_p', label: 'Primary system', style: S.gold, x: 80, y: 60, w: 200, h: 50 }),
  n({ id: 'n_d', label: '<b>DER</b><br/><i>local execution</i>', style: S.primary, x: 80, y: 150, w: 200, h: 60 }),
  n({ id: 'n_u', label: 'Operational units', style: S.wash, x: 80, y: 250, w: 200, h: 54 }),
  e({ id: 'en1', source: 'n_p', target: 'n_d' }),
  e({ id: 'en2', source: 'n_d', target: 'n_u' }),

  n({ id: 'g2', label: 'INDEPENDENT OPERATION', style: S.group, x: 380, y: 20, w: 320, h: 320 }),
  n({ id: 'i_p', label: 'Primary system', style: `${S.paper}strokeColor=${MAK_DANGER};fontColor=${MAK_DANGER};`, x: 440, y: 60, w: 200, h: 50 }),
  n({ id: 'i_d', label: '<b>DER</b><br/><i>local execution</i>', style: S.primary, x: 440, y: 150, w: 200, h: 60 }),
  n({ id: 'i_u', label: 'Operational units', style: S.wash, x: 440, y: 250, w: 200, h: 54 }),
  e({ id: 'ei1', source: 'i_p', target: 'i_d', label: 'unavailable', style: S.edgeBlocked }),
  e({ id: 'ei2', source: 'i_d', target: 'i_u' }),

  n({ id: 'g3', label: 'RECOVERY', style: S.group, x: 740, y: 20, w: 320, h: 320 }),
  n({ id: 'r_p', label: 'Primary system', style: S.gold, x: 800, y: 60, w: 200, h: 50 }),
  n({ id: 'r_d', label: '<b>DER</b><br/><i>local execution</i>', style: S.primary, x: 800, y: 150, w: 200, h: 60 }),
  n({ id: 'r_u', label: 'Operational units', style: S.wash, x: 800, y: 250, w: 200, h: 54 }),
  e({ id: 'er1', source: 'r_p', target: 'r_d', label: 'reconcile', style: S.edgeGold }),
  e({ id: 'er2', source: 'r_d', target: 'r_u' }),
], 1080, 360);

export const DIAGRAM_DER_ARCHITECTURE_LAYERS = diagram([
  n({ id: 'ext', label: 'INFORMATION SYSTEMS', style: S.group, x: 20, y: 20, w: 840, h: 90 }),
  n({ id: 'sa', label: 'System A', style: S.gold, x: 80, y: 50, w: 200, h: 44 }),
  n({ id: 'sb', label: 'System B', style: S.gold, x: 320, y: 50, w: 200, h: 44 }),
  n({ id: 'sc', label: 'System C', style: S.gold, x: 560, y: 50, w: 200, h: 44 }),

  n({ id: 'adapt', label: 'INTEGRATION ADAPTERS', style: S.group, x: 20, y: 130, w: 840, h: 90 }),
  n({ id: 'aa', label: 'Adapter A', style: S.wash, x: 80, y: 160, w: 200, h: 44 }),
  n({ id: 'ab', label: 'Adapter B', style: S.wash, x: 320, y: 160, w: 200, h: 44 }),
  n({ id: 'ac', label: 'Adapter C', style: S.wash, x: 560, y: 160, w: 200, h: 44 }),

  n({ id: 'core', label: 'DER | GENERIC RUNTIME CORE', style: S.group, x: 20, y: 240, w: 840, h: 160 }),
  n({ id: 'c1', label: 'Workflow execution · Shared data / state · Rules and validation', style: S.primary, x: 60, y: 270, w: 760, h: 36 }),
  n({ id: 'c2', label: 'Configuration · Security and audit · Durability / recovery', style: S.primary, x: 60, y: 316, w: 760, h: 36 }),
  n({ id: 'c3', label: 'Change journal · Synchronisation · Conflict reconciliation', style: S.primary, x: 60, y: 360, w: 760, h: 36 }),

  n({ id: 'api', label: 'Standard local application API', style: S.gold, x: 220, y: 420, w: 440, h: 40 }),

  n({ id: 'clients', label: 'CLIENTS', style: S.group, x: 20, y: 480, w: 840, h: 90 }),
  n({ id: 'cw', label: 'Web clients', style: S.wash, x: 80, y: 510, w: 200, h: 44 }),
  n({ id: 'cm', label: 'Mobile clients', style: S.wash, x: 320, y: 510, w: 200, h: 44 }),
  n({ id: 'cs', label: 'Service workstations', style: S.wash, x: 560, y: 510, w: 200, h: 44 }),

  e({ id: 'eSaAa', source: 'sa', target: 'aa' }),
  e({ id: 'eSbAb', source: 'sb', target: 'ab' }),
  e({ id: 'eScAc', source: 'sc', target: 'ac' }),
  e({ id: 'eAaC', source: 'aa', target: 'c1' }),
  e({ id: 'eAbC', source: 'ab', target: 'c1' }),
  e({ id: 'eAcC', source: 'ac', target: 'c1' }),
  e({ id: 'eC3Api', source: 'c3', target: 'api', style: S.edgeGold }),
  e({ id: 'eApiCw', source: 'api', target: 'cw' }),
  e({ id: 'eApiCm', source: 'api', target: 'cm' }),
  e({ id: 'eApiCs', source: 'api', target: 'cs' }),
], 880, 600);

export const DIAGRAM_DISTRIBUTED_WORKFLOW_PATTERNS = diagram([
  n({ id: 'seq', label: 'SEQUENTIAL', style: S.group, x: 20, y: 20, w: 360, h: 180 }),
  n({ id: 'seq_a', label: 'Activity A', style: S.wash, x: 50, y: 90, w: 90, h: 44 }),
  n({ id: 'seq_b', label: 'Activity B', style: S.wash, x: 170, y: 90, w: 90, h: 44 }),
  n({ id: 'seq_c', label: 'Activity C', style: S.wash, x: 290, y: 90, w: 90, h: 44 }),
  e({ id: 'eSab', source: 'seq_a', target: 'seq_b' }),
  e({ id: 'eSbc', source: 'seq_b', target: 'seq_c' }),

  n({ id: 'par', label: 'PARALLEL', style: S.group, x: 410, y: 20, w: 360, h: 180 }),
  n({ id: 'par_s', label: 'Start', style: S.circle, x: 440, y: 92, w: 50, h: 40 }),
  n({ id: 'par_a', label: 'Activity B', style: S.wash, x: 530, y: 50, w: 90, h: 44 }),
  n({ id: 'par_b', label: 'Activity C', style: S.wash, x: 530, y: 130, w: 90, h: 44 }),
  n({ id: 'par_j', label: 'Join', style: S.diamond, x: 660, y: 92, w: 90, h: 44 }),
  e({ id: 'ePsa', source: 'par_s', target: 'par_a' }),
  e({ id: 'ePsb', source: 'par_s', target: 'par_b' }),
  e({ id: 'ePaj', source: 'par_a', target: 'par_j' }),
  e({ id: 'ePbj', source: 'par_b', target: 'par_j' }),

  n({ id: 'cond', label: 'CONDITIONAL', style: S.group, x: 800, y: 20, w: 360, h: 180 }),
  n({ id: 'c_d', label: 'Decision', style: S.diamond, x: 830, y: 92, w: 90, h: 44 }),
  n({ id: 'c_a', label: 'Path A', style: S.wash, x: 950, y: 50, w: 90, h: 44 }),
  n({ id: 'c_b', label: 'Path B', style: S.wash, x: 950, y: 130, w: 90, h: 44 }),
  n({ id: 'c_c', label: 'Continue', style: S.gold, x: 1070, y: 92, w: 80, h: 44 }),
  e({ id: 'eCda', source: 'c_d', target: 'c_a' }),
  e({ id: 'eCdb', source: 'c_d', target: 'c_b' }),
  e({ id: 'eCac', source: 'c_a', target: 'c_c' }),
  e({ id: 'eCbc', source: 'c_b', target: 'c_c' }),
], 1180, 220);

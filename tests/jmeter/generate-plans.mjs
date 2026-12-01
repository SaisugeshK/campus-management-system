#!/usr/bin/env node
// Generates the JMeter test plans in tests/jmeter/plans from the definitions below (PLAN.md section 10), so the
// plans stay readable in code review. Regenerate after editing:  node tests/jmeter/generate-plans.mjs
//
// Every plan: HTTP defaults from properties (protocol, host, port), a cookie manager, the CSRF header taken from the
// XSRF-TOKEN cookie (run with -JCookieManager.save.cookies=true — tests/jmeter/run.mjs does), sign-in once per
// virtual user from a CSV of synthetic demo accounts with the password injected as -Jpassword=..., response-code
// assertions, think time, ramp-up and a fixed duration. Business rejections that are expected under concurrency
// (409 conflict, 422 rule) are accepted where noted; anything else counts as an error.
import { mkdirSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const esc = (s) => String(s).replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");

// ------------------------------------------------------------------ element builders: [xml, children]
const el = (xml, children = []) => ({ xml, children });
const render = (node, indent = "    ") => `${indent}${node.xml}\n${indent}<hashTree>\n${node.children.map((c) => render(c, indent + "  ")).join("")}${indent}</hashTree>\n`;

const httpDefaults = () => el(`<ConfigTestElement guiclass="HttpDefaultsGui" testclass="ConfigTestElement" testname="HTTP defaults">
      <elementProp name="HTTPsampler.Arguments" elementType="Arguments" guiclass="HTTPArgumentsPanel" testclass="Arguments"><collectionProp name="Arguments.arguments"/></elementProp>
      <stringProp name="HTTPSampler.protocol">\${__P(protocol,http)}</stringProp>
      <stringProp name="HTTPSampler.domain">\${__P(host,localhost)}</stringProp>
      <stringProp name="HTTPSampler.port">\${__P(port,8080)}</stringProp>
      <stringProp name="HTTPSampler.connect_timeout">5000</stringProp>
      <stringProp name="HTTPSampler.response_timeout">30000</stringProp>
      <stringProp name="HTTPSampler.implementation">HttpClient4</stringProp>
    </ConfigTestElement>`);

const cookies = () => el(`<CookieManager guiclass="CookiePanel" testclass="CookieManager" testname="Cookies (session + XSRF-TOKEN)">
      <collectionProp name="CookieManager.cookies"/>
      <boolProp name="CookieManager.clearEachIteration">false</boolProp>
      <boolProp name="CookieManager.controlledByThreadGroup">false</boolProp>
    </CookieManager>`);

const headers = () => el(`<HeaderManager guiclass="HeaderPanel" testclass="HeaderManager" testname="JSON + CSRF headers">
      <collectionProp name="HeaderManager.headers">
        <elementProp name="" elementType="Header"><stringProp name="Header.name">Content-Type</stringProp><stringProp name="Header.value">application/json</stringProp></elementProp>
        <elementProp name="" elementType="Header"><stringProp name="Header.name">Accept</stringProp><stringProp name="Header.value">application/json</stringProp></elementProp>
        <elementProp name="" elementType="Header"><stringProp name="Header.name">X-XSRF-TOKEN</stringProp><stringProp name="Header.value">\${COOKIE_XSRF-TOKEN}</stringProp></elementProp>
      </collectionProp>
    </HeaderManager>`);

const csv = (file, vars) => el(`<CSVDataSet guiclass="TestBeanGUI" testclass="CSVDataSet" testname="Accounts (${file})">
      <stringProp name="filename">\${__P(dataDir,../data)}/${file}</stringProp>
      <stringProp name="fileEncoding">UTF-8</stringProp>
      <stringProp name="variableNames">${vars}</stringProp>
      <boolProp name="ignoreFirstLine">true</boolProp>
      <stringProp name="delimiter">,</stringProp>
      <boolProp name="quotedData">false</boolProp>
      <boolProp name="recycle">true</boolProp>
      <boolProp name="stopThread">false</boolProp>
      <stringProp name="shareMode">shareMode.all</stringProp>
    </CSVDataSet>`);

const threadGroup = (name, users, ramp, children) => el(`<ThreadGroup guiclass="ThreadGroupGui" testclass="ThreadGroup" testname="${esc(name)}">
      <stringProp name="ThreadGroup.on_sample_error">continue</stringProp>
      <elementProp name="ThreadGroup.main_controller" elementType="LoopController" guiclass="LoopControlPanel" testclass="LoopController">
        <boolProp name="LoopController.continue_forever">false</boolProp>
        <intProp name="LoopController.loops">-1</intProp>
      </elementProp>
      <stringProp name="ThreadGroup.num_threads">${users}</stringProp>
      <stringProp name="ThreadGroup.ramp_time">${ramp}</stringProp>
      <boolProp name="ThreadGroup.scheduler">true</boolProp>
      <stringProp name="ThreadGroup.duration">\${__P(duration,120)}</stringProp>
      <stringProp name="ThreadGroup.delay">0</stringProp>
      <boolProp name="ThreadGroup.same_user_on_next_iteration">true</boolProp>
    </ThreadGroup>`, children);

const onceOnly = (children) => el(`<OnceOnlyController guiclass="OnceOnlyControllerGui" testclass="OnceOnlyController" testname="Sign in once per user"/>`, children);

const ifc = (name, condition, children) => el(`<IfController guiclass="IfControllerPanel" testclass="IfController" testname="${esc(name)}">
      <stringProp name="IfController.condition">${esc(condition)}</stringProp>
      <boolProp name="IfController.evaluateAll">false</boolProp>
      <boolProp name="IfController.useExpression">true</boolProp>
    </IfController>`, children);

const throughput = (name, percent, children) => el(`<ThroughputController guiclass="ThroughputControllerGui" testclass="ThroughputController" testname="${esc(name)} (${percent}%)">
      <intProp name="ThroughputController.style">1</intProp>
      <boolProp name="ThroughputController.perThread">false</boolProp>
      <intProp name="ThroughputController.maxThroughput">1</intProp>
      <FloatProperty><name>ThroughputController.percentThroughput</name><value>${percent}.0</value><savedValue>0.0</savedValue></FloatProperty>
    </ThroughputController>`, children);

const think = () => el(`<UniformRandomTimer guiclass="UniformRandomTimerGui" testclass="UniformRandomTimer" testname="Think time">
      <stringProp name="ConstantTimer.delay">\${__P(thinkMs,1000)}</stringProp>
      <stringProp name="RandomTimer.range">2000</stringProp>
    </UniformRandomTimer>`);

const assertCodes = (codes) => el(`<ResponseAssertion guiclass="AssertionGui" testclass="ResponseAssertion" testname="Status ${codes.join("/")}">
      <collectionProp name="Asserion.test_strings">${codes.map((c) => `<stringProp name="${c}">${c}</stringProp>`).join("")}</collectionProp>
      <stringProp name="Assertion.custom_message">Unexpected status</stringProp>
      <stringProp name="Assertion.test_field">Assertion.response_code</stringProp>
      <boolProp name="Assertion.assume_success">true</boolProp>
      <intProp name="Assertion.test_type">40</intProp>
    </ResponseAssertion>`);

const extract = (variable, path, match = "1") => el(`<JSONPostProcessor guiclass="JSONPostProcessorGui" testclass="JSONPostProcessor" testname="Extract ${variable}">
      <stringProp name="JSONPostProcessor.referenceNames">${variable}</stringProp>
      <stringProp name="JSONPostProcessor.jsonPathExprs">${esc(path)}</stringProp>
      <stringProp name="JSONPostProcessor.match_numbers">${match}</stringProp>
      <stringProp name="JSONPostProcessor.defaultValues">NOT_FOUND</stringProp>
    </JSONPostProcessor>`);

const groovy = (name, script) => el(`<JSR223PostProcessor guiclass="TestBeanGUI" testclass="JSR223PostProcessor" testname="${esc(name)}">
      <stringProp name="scriptLanguage">groovy</stringProp>
      <stringProp name="parameters"></stringProp>
      <stringProp name="filename"></stringProp>
      <stringProp name="cacheKey">true</stringProp>
      <stringProp name="script">${esc(script)}</stringProp>
    </JSR223PostProcessor>`);

function http(name, method, path, { body, codes = [200], extras = [] } = {}) {
  const args = body === undefined
    ? `<elementProp name="HTTPsampler.Arguments" elementType="Arguments" guiclass="HTTPArgumentsPanel" testclass="Arguments"><collectionProp name="Arguments.arguments"/></elementProp>`
    : `<boolProp name="HTTPSampler.postBodyRaw">true</boolProp>
      <elementProp name="HTTPsampler.Arguments" elementType="Arguments"><collectionProp name="Arguments.arguments">
        <elementProp name="" elementType="HTTPArgument"><boolProp name="HTTPArgument.always_encode">false</boolProp><stringProp name="Argument.value">${esc(body)}</stringProp><stringProp name="Argument.metadata">=</stringProp></elementProp>
      </collectionProp></elementProp>`;
  return el(`<HTTPSamplerProxy guiclass="HttpTestSampleGui" testclass="HTTPSamplerProxy" testname="${esc(name)}">
      <stringProp name="HTTPSampler.path">${esc(path)}</stringProp>
      <stringProp name="HTTPSampler.method">${method}</stringProp>
      <boolProp name="HTTPSampler.follow_redirects">false</boolProp>
      <boolProp name="HTTPSampler.use_keepalive">true</boolProp>
      ${args}
    </HTTPSamplerProxy>`, [assertCodes(codes), ...extras]);
}

// Sign in: CSRF cookie, log in (session changes), fresh CSRF token for the new session.
const signIn = () => onceOnly([
  http("00 CSRF token", "GET", "/api/v1/auth/csrf", { codes: [200, 204] }),
  // The CSV moves to a new row every iteration, but the session stays signed in as this account: remember its role.
  http("01 Sign in", "POST", "/api/v1/auth/login", { body: '{"email":"${email}","password":"${__P(password)}"}',
    extras: [groovy("Remember signed-in role", "vars.put('myRole', vars.get('role'))")] }),
  http("02 CSRF token after sign-in", "GET", "/api/v1/auth/csrf", { codes: [200, 204] }),
]);

const reads = () => [
  http("Dashboard", "GET", "/api/v1/dashboard"),
  http("Notifications", "GET", "/api/v1/notifications?page=0&size=20"),
  http("Circulars feed", "GET", "/api/v1/posts"),
  http("Events calendar", "GET", "/api/v1/events"),
  http("Library search", "GET", "/api/v1/library/titles?q=${__RandomFromMultipleVars(q1|q2|q3)}"),
  http("My requests", "GET", "/api/v1/requests"),
];

function plan(file, title, comment, groups) {
  const xml = `<?xml version="1.0" encoding="UTF-8"?>
<!-- Generated by tests/jmeter/generate-plans.mjs — edit the generator, not this file. -->
<jmeterTestPlan version="1.2" properties="5.0" jmeter="5.6.3">
  <hashTree>
    <TestPlan guiclass="TestPlanGui" testclass="TestPlan" testname="${esc(title)}">
      <stringProp name="TestPlan.comments">${esc(comment)}</stringProp>
      <boolProp name="TestPlan.functional_mode">false</boolProp>
      <boolProp name="TestPlan.serialize_threadgroups">false</boolProp>
      <elementProp name="TestPlan.user_defined_variables" elementType="Arguments" guiclass="ArgumentsPanel" testclass="Arguments">
        <collectionProp name="Arguments.arguments">
          <elementProp name="q1" elementType="Argument"><stringProp name="Argument.name">q1</stringProp><stringProp name="Argument.value">programming</stringProp><stringProp name="Argument.metadata">=</stringProp></elementProp>
          <elementProp name="q2" elementType="Argument"><stringProp name="Argument.name">q2</stringProp><stringProp name="Argument.value">mathematics</stringProp><stringProp name="Argument.metadata">=</stringProp></elementProp>
          <elementProp name="q3" elementType="Argument"><stringProp name="Argument.name">q3</stringProp><stringProp name="Argument.value">algorithms</stringProp><stringProp name="Argument.metadata">=</stringProp></elementProp>
        </collectionProp>
      </elementProp>
    </TestPlan>
    <hashTree>
${[httpDefaults(), cookies(), headers(), ...groups].map((n) => render(n, "      ")).join("")}    </hashTree>
  </hashTree>
</jmeterTestPlan>
`;
  writeFileSync(join(here, "plans", file), xml);
  console.log(`plans/${file}`);
}

mkdirSync(join(here, "plans"), { recursive: true });

plan("auth.jmx", "Authentication", "Repeated sign-in, profile, sign-out. Raise app.security.login-ip-limit on the test environment: all virtual users share one client address.", [
  threadGroup("Sign in and out", "${__P(users,20)}", "${__P(rampup,30)}", [csv("all-users.csv", "email,role"),
    http("CSRF token", "GET", "/api/v1/auth/csrf", { codes: [200, 204] }),
    http("Sign in", "POST", "/api/v1/auth/login", { body: '{"email":"${email}","password":"${__P(password)}"}' }),
    http("Who am I", "GET", "/api/v1/auth/me"),
    http("CSRF token after sign-in", "GET", "/api/v1/auth/csrf", { codes: [200, 204] }),
    http("Sign out", "POST", "/api/v1/auth/logout", { codes: [204] }),
    think()]),
]);

plan("read-workload.jmx", "Dashboard and read workload", "Signed-in staff and students browsing: dashboard, notifications, circulars, events, library, requests.", [
  threadGroup("Readers", "${__P(users,50)}", "${__P(rampup,60)}", [csv("all-users.csv", "email,role"), signIn(), ...reads(), think()]),
]);

plan("attendance-submission.jmx", "Attendance submission", "Faculty open one of their recent classes and submit attendance (everyone present). Locked or not-yet-open sessions answer 409/422, which is expected.", [
  threadGroup("Faculty marking attendance", "${__P(users,10)}", "${__P(rampup,20)}", [csv("faculty.csv", "email,role"), signIn(),
    http("My recent classes", "GET", "/api/v1/sessions?mine=true&from=${__timeShift(yyyy-MM-dd,,P-2D,,)}&to=${__time(yyyy-MM-dd,)}", { extras: [extract("sessionId", "$[?(@.status != 'CANCELLED')].id", "0")] }),
    ifc("Has a class", '${__jexl3("${sessionId}" != "NOT_FOUND")}', [
      http("Attendance sheet", "GET", "/api/v1/attendance/sessions/${sessionId}", { extras: [groovy("Build marks (all present)", `
def json = new groovy.json.JsonSlurper().parseText(prev.getResponseDataAsString())
def marks = (json.rows ?: []).collect { [studentId: it.studentId, status: 'PRESENT'] }
vars.put('canMark', String.valueOf(json.canMark && !marks.isEmpty()))
vars.put('marksBody', groovy.json.JsonOutput.toJson([marks: marks]))`)] }),
      ifc("Sheet is open", '${__jexl3("${canMark}" == "true")}', [
        http("Submit attendance", "POST", "/api/v1/attendance/sessions/${sessionId}", { body: "${marksBody}", codes: [200, 409, 422] }),
      ]),
    ]),
    think()]),
]);

plan("approval-decisions.jmx", "Approval decisions", "Faculty raise general requests in CSE while the CSE head of department works through the approvals inbox. Two decisions racing for one stage answer 409, which is expected.", [
  threadGroup("Requesters (CSE faculty)", "${__P(users,10)}", "${__P(rampup,20)}", [csv("cse-faculty.csv", "email,role"), signIn(),
    onceOnly([http("Departments", "GET", "/api/v1/departments", { extras: [extract("cseId", "$[?(@.code == 'CSE')].id")] })]),
    http("Raise and submit request", "POST", "/api/v1/requests", { codes: [201], body: '{"requestType":"GENERAL","title":"Load test ${__UUID()}","departmentId":"${cseId}","payload":"{\\"description\\":\\"load test\\"}","submit":true}' }),
    think()]),
  threadGroup("Approver (CSE head)", "${__P(approvers,2)}", "5", [csv("cse-hod.csv", "email,role"), signIn(),
    http("Approvals inbox", "GET", "/api/v1/approvals/inbox", { extras: [extract("requestId", "$[*].request.id", "0")] }),
    ifc("Something to decide", '${__jexl3("${requestId}" != "NOT_FOUND")}', [
      http("Approve", "POST", "/api/v1/requests/${requestId}/decisions", { body: '{"action":"APPROVE","comment":"Load test"}', codes: [200, 409, 422] }),
    ]),
    think()]),
]);

plan("appointment-booking.jmx", "Appointment booking", "Students look up the CSE head's free slots and book one. Two students taking the same slot answer 409, which is expected.", [
  threadGroup("Students booking", "${__P(users,20)}", "${__P(rampup,30)}", [csv("students.csv", "email,role"), signIn(),
    onceOnly([http("Find host", "GET", "/api/v1/appointments/hosts?q=${__P(hostQuery,Kavita)}", { extras: [extract("hostId", "$[0].hostId")] })]),
    http("Free slots", "GET", "/api/v1/appointments/hosts/${hostId}/slots?from=${__time(yyyy-MM-dd,)}&to=${__timeShift(yyyy-MM-dd,,P${__P(slotDays,14)}D,,)}",
      { extras: [extract("slotStart", "$[?(@.available == true)].startAt", "0")] }),
    ifc("A slot is free", '${__jexl3("${slotStart}" != "NOT_FOUND")}', [
      http("Book", "POST", "/api/v1/appointments", { body: '{"hostId":"${hostId}","startAt":"${slotStart}","title":"Load test meeting","purpose":"Synthetic load test","mode":"IN_PERSON"}', codes: [201, 409, 422] }),
    ]),
    think()]),
]);

plan("results-spike.jmx", "Result publication read spike", "Many students opening their results at once (short ramp-up), as on publication day.", [
  threadGroup("Students reading results", "${__P(users,50)}", "${__P(rampup,5)}", [csv("students.csv", "email,role"), signIn(),
    http("My results", "GET", "/api/v1/results/me"),
    http("Degree progress", "GET", "/api/v1/registrations/progress"),
    http("Dashboard", "GET", "/api/v1/dashboard"),
    think()]),
]);

plan("mixed-workload.jmx", "Mixed workload", "Reads for everyone, with a share of writes by faculty (requests) and students (help-desk tickets). The default for the 50-user acceptance run.", [
  threadGroup("Mixed users", "${__P(users,50)}", "${__P(rampup,60)}", [csv("all-users.csv", "email,role"), signIn(),
    throughput("Read pages", 70, reads()),
    throughput("Results and progress", 10, [ifc("Student", '${__jexl3("${myRole}" == "student")}', [http("My results", "GET", "/api/v1/results/me")])]),
    throughput("Faculty raises a request", 10, [ifc("Faculty", '${__jexl3("${myRole}" == "faculty")}', [
      onceOnly([http("Departments", "GET", "/api/v1/departments", { extras: [extract("deptId", "$[0].id")] })]),
      http("Raise request", "POST", "/api/v1/requests", { codes: [201], body: '{"requestType":"GENERAL","title":"Load test ${__UUID()}","departmentId":"${deptId}","payload":"{\\"description\\":\\"load test\\"}","submit":false}' })])]),
    throughput("Student raises a ticket", 10, [ifc("Student", '${__jexl3("${myRole}" == "student")}', [
      http("Raise ticket", "POST", "/api/v1/services/tickets", { codes: [201], body: '{"category":"OTHER","priority":"LOW","subject":"Load test","description":"Synthetic load test ticket"}' })])]),
    think()]),
]);

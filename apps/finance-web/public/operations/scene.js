/* Decorative simulation only. Values never represent live financial records. */
(() => {
  'use strict';
  const scene = document.getElementById('scene');
  const stages = [
    { name: 'Loading', label: 'Loading the next delivery', value: 640, unit: 'bags loaded', caption: '32.00 tonnes · Grade 42.5R · Bagged cement', story: 'Cement is packed, counted and loaded. Every bag begins a traceable journey.', board: 'LOADING', reading: '640 BAGS' },
    { name: 'Weighbridge', label: 'Weight verified. Ready to move.', value: 32000, unit: 'kg net', caption: 'Gross 46,800 kg − Tare 14,800 kg · Weight verified', story: 'The loaded truck is weighed. Verified tonnage connects the physical delivery to its billing record.', board: 'VERIFIED', reading: '32 000 KG' },
    { name: 'Dispatch', label: 'A delivery leaves. A record follows.', value: 32, unit: 'tonnes dispatched', caption: 'Delivery DN-00482 · Cleared for departure', story: 'The gate opens and the delivery is recorded, ready for the finance team to bill.', board: 'CLEARED', reading: 'DN-00482' },
    { name: 'Invoice', label: 'From a delivery to an invoice.', value: 54400, unit: 'GH₵ invoiced', caption: 'Illustrative invoice · 640 bags × GH₵ 85', story: 'Verified delivery quantities become an invoice. Operations and finance share the same story.', board: 'INVOICED', reading: 'GH₵ 54 400' },
    { name: 'Payment', label: 'Payment received. Account updated.', value: 54400, unit: 'GH₵ received', caption: 'Illustrative bank transfer · Receipt recorded', story: 'A receipt records the customer’s payment and allocates it to the outstanding invoice.', board: 'RECEIVED', reading: 'GH₵ 54 400' },
    { name: 'Reconciled', label: 'Every movement, accounted for.', value: 0, unit: 'GH₵ outstanding', caption: 'Payment matched · Invoice settled · Journey complete', story: 'The bank transaction is matched. From the first bag to the final posting, the journey balances.', board: 'BALANCED', reading: 'ALL MATCHED' }
  ];
  scene.innerHTML = `<svg viewBox="0 0 900 430" role="group" aria-labelledby="plant-title plant-desc">
    <title id="plant-title">Golden Cement factory operations simulation</title>
    <desc id="plant-desc">Golden Cement factory at blue hour with helmeted operators, an engineer and maintenance staff walking along the loading-bay walkway, behind two continuous lanes of trucks: empty flatbeds and bulk tankers heading for pickup, and bagged and bulk cement deliveries departing past a side-facing helmeted traffic marshal beckoning drivers forward and a supervisor logging departing truck registrations in a protected area behind a reflective barrier with amber and red warning lamps.</desc>
    <defs><linearGradient id="factory-gold" x2="0" y2="1"><stop stop-color="#f6e4ab"/><stop offset=".5" stop-color="#e1bb65"/><stop offset="1" stop-color="#b68b3e"/></linearGradient><symbol id="golden-cement-wordmark" viewBox="0 0 520 128"><image href="assets/golden-cement-emblem.webp" x="0" y="6" width="128" height="117"/><text x="144" y="80" textLength="370" lengthAdjust="spacingAndGlyphs" fill="url(#factory-gold)" style="font:800 58px Inter,Arial,sans-serif">GOLDEN CEMENT</text><text x="146" y="114" textLength="366" lengthAdjust="spacing" fill="#e5d4a7" style="font:700 21px Inter,Arial,sans-serif;letter-spacing:9px">GHANA LTD.</text></symbol><linearGradient id="photo-shade" x2="0" y2="1"><stop stop-color="#081912" stop-opacity=".1"/><stop offset=".7" stop-color="#081912" stop-opacity="0"/><stop offset="1" stop-color="#081912" stop-opacity=".85"/></linearGradient></defs>
    <image href="assets/plant-blue-hour.webp" x="0" y="-150" width="900" height="600" preserveAspectRatio="xMidYMid slice"/>
    <rect width="900" height="430" fill="url(#photo-shade)"/>
    <g class="factory-brand" role="img" aria-label="Golden Cement manufacturing plant">
      <rect x="421" y="124" width="252" height="54" rx="2" fill="#070d09" opacity=".35" transform="translate(1 3)"/>
      <rect x="421" y="124" width="252" height="54" rx="2" fill="#173126" stroke="#a68b51" stroke-width=".7"/>
      <rect x="424" y="127" width="246" height="48" rx="1" fill="none" stroke="#e1bb65" stroke-opacity=".23" stroke-width=".4"/>
      <use href="#golden-cement-wordmark" x="450" y="126" width="194" height="41"/>
      <text x="547" y="170" text-anchor="middle" fill="#e5d4a7" font-size="4.5" letter-spacing="2.2">MANUFACTURING PLANT</text>
      <g fill="#b49c66"><circle cx="426" cy="129" r=".8"/><circle cx="668" cy="129" r=".8"/><circle cx="426" cy="173" r=".8"/><circle cx="668" cy="173" r=".8"/></g>
    </g>
    <defs><clipPath id="factory-walkway-bounds"><rect width="900" height="430"/></clipPath></defs><g id="workers-layer" aria-hidden="true" clip-path="url(#factory-walkway-bounds)"></g>
    <g id="inbound-layer" aria-hidden="true"></g>
    <g id="traffic-layer"></g>
    <g class="staff-safety-area" role="img" aria-label="Protected staff area with reflective barrier, amber beacons and red marker lamps">
      <path d="M704 369H873V395H704Z" fill="#dfc984" fill-opacity=".045" stroke="#e5cf8b" stroke-opacity=".55" stroke-width=".8" stroke-dasharray="4 3"/>
      <ellipse cx="787" cy="369" rx="82" ry="2" fill="#07110c" opacity=".35"/>
      <image class="safety-barrier" href="assets/staff-safety-barrier.webp" x="700" y="319" width="174" height="58"/>
    </g>
    <g id="marshal-layer" aria-hidden="true"></g>
    <g class="photo-status"><rect x="24" y="22" width="185" height="51" rx="7" fill="#091b16" fill-opacity=".85" stroke="#c7dda3" stroke-opacity=".2"/><circle cx="39" cy="39" r="3" fill="#b5d99a"/><text id="board-label" x="50" y="42" fill="#c7dda3" font-size="9" letter-spacing="1">LOADING</text><text id="board-value" x="38" y="61" fill="#f2ecd5" font-size="12">640 BAGS</text></g>
    <g class="document"><rect x="574" y="23" width="301" height="52" rx="7" fill="#091b16" fill-opacity=".85" stroke="#c7dda3" stroke-opacity=".2"/><text x="591" y="44" font-size="9" fill="#abbca1" letter-spacing="1">INVOICE / ILLUSTRATIVE</text><text x="591" y="63" font-size="14" fill="#f0ecd5">GH₵ 54,400</text></g>
    <g class="payment"><rect x="681" y="91" width="194" height="34" rx="7" fill="#112a1d" fill-opacity=".9"/><text x="695" y="112" font-size="10" fill="#d3e2b4">✓ PAYMENT RECEIVED</text></g>
    <g class="reconciled"><rect x="681" y="139" width="194" height="34" rx="7" fill="#c2d99d"/><text x="695" y="160" font-size="10" fill="#23482e">✓ RECONCILED / GH₵ 0</text></g>
    <text x="24" y="408" font-size="8" letter-spacing="2" fill="#d0d5b9">GOLDEN CEMENT / PICKUP &amp; DISPATCH</text>
  </svg>`;
  const svg = scene.querySelector('svg');
  // Both lanes draw from the same fleet. Cab and trailer panels share their
  // paint treatment; cement bags, tyres and mechanical parts stay photographic.
  const fleet = [
    { id: 'forest', name: 'Forest green', paint: 'grayscale(1) sepia(1) saturate(3) hue-rotate(75deg) brightness(.72)' },
    { id: 'blue', name: 'Royal blue', paint: 'grayscale(1) sepia(1) saturate(4) hue-rotate(165deg) brightness(.85)' },
    { id: 'burgundy', name: 'Burgundy', paint: 'grayscale(1) sepia(1) saturate(4) hue-rotate(310deg) brightness(.68)' },
  ];
  const tanker = { file: 'truck-tanker.webp', wheels: [234,450,669,1415,1948], cy: 583, bulk: true };
  const palettes = fleet.map((truck, index) => ({
    type: (index === 1 ? 'Bulk cement tanker · ' : 'Bagged cement · ') + truck.name,
    fleet: truck.id, paintFilter: truck.paint,
    ...(index === 1 ? tanker : { file: 'truck-bagged.webp', wheels: [326,585,848,1574,1898], cy: 574 }),
  }));
  const traffic = Array.from({ length: 3 }, (_, index) => {
    const vehicle = document.createElementNS('http://www.w3.org/2000/svg', 'g');
    vehicle.classList.add('traffic-vehicle');
    vehicle.setAttribute('aria-hidden', 'true');
    svg.querySelector('#traffic-layer').append(vehicle);
    return { element: vehicle, offset: index * 520, journey: -1, x: 0, index };
  });
  function photographVehicle(vehicle, palette) {
    const image = `<image href="assets/${palette.file}" x="100" y="267" width="300" height="100"/>`;
    // Preserve the complete tyre and its contact patch in the base photograph.
    // Blend a small rotating hub over the rim, never a rotating tyre/body fragment.
    vehicle.element.innerHTML = image + palette.wheels.map((center, index) => {
      const cx = 100 + center / 2172 * 300;
      const cy = 267 + palette.cy / 724 * 100;
      const radius = 4.2;
      const id = `hub-${vehicle.lane || "outbound"}-${vehicle.index}-${index}`;
      return `<defs><radialGradient id="${id}-fade"><stop offset="0.65" stop-color="white"/><stop offset="1" stop-color="black"/></radialGradient><mask id="${id}" maskUnits="userSpaceOnUse" x="${cx-radius}" y="${cy-radius}" width="${radius*2}" height="${radius*2}"><circle cx="${cx}" cy="${cy}" r="${radius}" fill="url(#${id}-fade)"/></mask></defs><g mask="url(#${id})"><g class="photo-wheel" data-cx="${cx}" data-cy="${cy}">${image}</g></g>`;
    }).join('');
    const paintId = 'paint-' + (vehicle.lane || 'outbound') + '-' + vehicle.index;
    // Clip the treatment to painted panels, never the load or the wheel contact
    // patches. Coordinates use the same photographic space as the rotating hubs.
    const bodyPanels = palette.bulk
      ? '<rect x="113" y="282" width="207" height="44"/>'
      : vehicle.lane === 'inbound'
      ? '<rect x="104" y="321" width="230" height="7"/><rect x="207" y="332" width="52" height="12"/>'
      : '<rect x="108" y="313" width="230" height="17"/>';
    if (palette.paintFilter) {
      // Subtract every complete wheel from the paint overlay, including the top
      // of the front tyre where the cab panel clipping region overlaps it.
      const clearanceId = paintId + '-wheel-clearance';
      const wheelClearance = palette.wheels.map(center => {
        const cx = 100 + center / 2172 * 300;
        const cy = 267 + palette.cy / 724 * 100;
        return '<circle cx="' + cx + '" cy="' + cy + '" r="16" fill="black"/>';
      }).join('');
      vehicle.element.insertAdjacentHTML('beforeend', '<defs><clipPath id="' + paintId + '"><rect x="334" y="267" width="66" height="72"/>' + bodyPanels + '</clipPath><mask id="' + clearanceId + '" maskUnits="userSpaceOnUse" x="100" y="267" width="300" height="100"><rect x="100" y="267" width="300" height="100" fill="white"/>' + wheelClearance + '</mask></defs><g class="truck-paint" clip-path="url(#' + paintId + ')" mask="url(#' + clearanceId + ')" data-color="' + palette.fleet + '"><g style="filter:' + palette.paintFilter + '">' + image + '</g></g>');
    }
    // The empty flatbed photograph has a roof air deflector. Reuse that exact
    // photographic part on its loaded counterpart, retaining the same cab paint.
    if (vehicle.lane !== 'inbound' && !palette.bulk) {
      const roofId = 'roof-deflector-' + vehicle.index;
      vehicle.element.insertAdjacentHTML('beforeend', '<defs><clipPath id="' + roofId + '"><path d="M350 270 L353 270 L375 286 L350 286 Z"/></clipPath></defs><g class="truck-roof-deflector" clip-path="url(#' + roofId + ')" style="filter:' + palette.paintFilter + '"><image href="assets/truck-empty.webp" x="100" y="267" width="300" height="100"/></g>');
    }
    // Keep lettering readable on the mirrored inbound photographs.
    const brandTransform = vehicle.lane === 'inbound' ? 'translate(430 0) scale(-1 1)' : '';
    const brandY = palette.bulk ? 294 : vehicle.lane === 'inbound' ? 320.5 : 314;
    const brandHeight = palette.bulk ? 18 : vehicle.lane === 'inbound' ? 6 : 13;
    vehicle.element.insertAdjacentHTML('beforeend', '<g class="truck-brand" transform="' + brandTransform + '"><use href="#golden-cement-wordmark" x="180" y="' + brandY + '" width="70" height="' + brandHeight + '"/></g>');
    vehicle.hubs = [...vehicle.element.querySelectorAll('.photo-wheel')];
    vehicle.element.dataset.fleet = palette.fleet;
    vehicle.element.dataset.color = fleet.find(truck => truck.id === palette.fleet).name;
  }
  // Eight gait phases, at a cadence set by ground distance rather than time.
  // Each cell is baseline-aligned; independent phase offsets avoid marching in sync.
  // Measured opaque boot soles and stance contacts for each photographic frame.
  const workerFeet = [[{"bottom":276,"contactX":131.878},{"bottom":274,"contactX":141.73},{"bottom":275,"contactX":119.99},{"bottom":276,"contactX":129.701},{"bottom":275,"contactX":158.915},{"bottom":274,"contactX":135.287},{"bottom":275,"contactX":120.564},{"bottom":273,"contactX":127.651}],[{"bottom":277.333,"contactX":134.915},{"bottom":274.333,"contactX":136.699},{"bottom":276.333,"contactX":120.733},{"bottom":275.333,"contactX":127.354},{"bottom":276.333,"contactX":104.651},{"bottom":275.333,"contactX":131.694},{"bottom":273.333,"contactX":108.839},{"bottom":277.333,"contactX":67.205}],[{"bottom":278.667,"contactX":128.167},{"bottom":274.667,"contactX":138.684},{"bottom":275.667,"contactX":121.46},{"bottom":275.667,"contactX":130.97},{"bottom":276.667,"contactX":148.173},{"bottom":276.667,"contactX":132.699},{"bottom":276.667,"contactX":121.07},{"bottom":277.667,"contactX":70.75}]];
  const walkwayGround = 280;
  const workers = [
    { row: 0, direction: 1, speed: 18, offset: 230, phase: 0, y: walkwayGround - 43, duty: 'Loading-bay operator' },
    { row: 1, direction: -1, speed: 21, offset: 360, phase: 3, y: walkwayGround - 43, duty: 'Engineer inspecting the loading bays' },
    { row: 2, direction: 1, speed: 16, offset: 720, phase: 6, y: walkwayGround - 43, duty: 'Maintenance technician carrying tools' },
  ].map((worker) => {
    const element = document.createElementNS('http://www.w3.org/2000/svg', 'g');
    element.classList.add('plant-worker');
    element.dataset.duty = worker.duty;
    element.innerHTML = '<ellipse class="worker-shadow" cx="17" cy="43.4" rx="6" ry=".9" fill="#09120b" opacity=".25"/><ellipse class="worker-contact" cx="17" cy="43.1" rx="2.8" ry=".5" fill="#07110a" opacity=".65"/><svg class="worker-sprite" width="34" height="46" preserveAspectRatio="none" overflow="hidden"><image href="assets/workers-walk-v2.webp" width="1774" height="887"/></svg>';
    svg.querySelector('#workers-layer').append(element);
    return { ...worker, element, sprite: element.querySelector('.worker-sprite'), shadow: element.querySelector('.worker-shadow'), contact: element.querySelector('.worker-contact') };
  });
  function renderWorkers(time) {
    for (const worker of workers) {
      const walked = time / 1000 * worker.speed;
      const progress = (walked + worker.offset) % 1020;
      const x = worker.direction === 1 ? progress - 60 : 960 - progress;
      // A complete two-step stride covers 28 scene units (~1.2 metres).
      const frame = Math.floor(walked / 28 * 8 + worker.phase) % 8;
      worker.element.dataset.gaitFrame = String(frame);
      worker.element.setAttribute('transform', worker.direction === 1
        ? 'translate(' + x.toFixed(2) + ' ' + worker.y + ')'
        : 'translate(' + (x + 34).toFixed(2) + ' ' + worker.y + ') scale(-1 1)');
      const sole = workerFeet[worker.row][frame];
      const sourceGround = 43 / 46 * (887 / 3);
      const cropY = worker.row * 887 / 3 + sole.bottom - sourceGround;
      worker.sprite.setAttribute('viewBox', (frame * 1774 / 8) + ' ' + cropY + ' ' + (1774 / 8) + ' ' + (887 / 3));
      const contactX = sole.contactX / (1774 / 8) * 34;
      worker.shadow.setAttribute('cx', contactX.toFixed(3));
      worker.contact.setAttribute('cx', contactX.toFixed(3));
      worker.element.dataset.groundY = String(walkwayGround);
    }
  }
  renderWorkers(0);
  const inboundPalettes = fleet.map((truck, index) => ({
    type: (index === 1 ? 'Empty bulk tanker · ' : 'Empty flatbed · ') + truck.name,
    fleet: truck.id, paintFilter: truck.paint,
    ...(index === 1 ? tanker : { file: 'truck-empty.webp', wheels: [278,473,668,1445,1930], cy: 553 }),
  }));
  const inbound = Array.from({ length: 3 }, (_, index) => {
    const element = document.createElementNS('http://www.w3.org/2000/svg', 'g');
    element.classList.add('inbound-vehicle');
    // Reverse the photograph in its own local coordinate system. Translate only
    // the outer vehicle so its heading never changes during an on-screen trip.
    const photograph = document.createElementNS('http://www.w3.org/2000/svg', 'g');
    photograph.setAttribute('transform', 'translate(315 -3) scale(-.84 .84)');
    element.append(photograph);
    svg.querySelector('#inbound-layer').append(element);
    const vehicle = { element: photograph, outer: element, index, lane: 'inbound', offset: index * 520, journey: -1 };
    photographVehicle(vehicle, inboundPalettes[index % fleet.length]);
    return vehicle;
  });
  // On the near shoulder, clear of both traffic lanes. His planted feet never
  // translate; only the photographic hand-signal sequence advances.
  const marshal = document.createElementNS('http://www.w3.org/2000/svg', 'g');
  marshal.classList.add('traffic-marshal');
  marshal.dataset.facing = 'approaching-traffic-left';
  marshal.setAttribute('transform', 'translate(733 323)');
  marshal.innerHTML = '<ellipse cx="23" cy="64" rx="11" ry="1.8" fill="#07110c" opacity=".5"/><svg class="marshal-sprite" width="34" height="66" overflow="hidden"><defs><clipPath id="marshal-frame-crop"><rect x="0" y="0" width="271.5" height="724"/></clipPath></defs><image href="assets/marshal-beckon-v2.webp" width="2172" height="724" clip-path="url(#marshal-frame-crop)"/></svg>';
  svg.querySelector('#marshal-layer').append(marshal);
  const marshalSprite = marshal.querySelector('.marshal-sprite');
  function renderMarshal(time) {
    // A continuous 0.92-second beckon, with eight distinct arm positions.
    // Sole anchors keep the body planted while the forearm draws drivers forward.
    const frame = Math.floor(time / 115) % 8;
    marshal.dataset.signalFrame = String(frame);
    marshalSprite.querySelector('#marshal-frame-crop rect').setAttribute('x', String(frame * 271.5));
    const anchors = [189.5,190.5,190.5,190,190.5,190.5,190,191.5];
    const baselines = [704,704,704,704,704,704,704,704];
    marshalSprite.setAttribute('viewBox', (frame * 271.5 + anchors[frame] - anchors[0]) + ' ' + (baselines[frame] - baselines[0]) + ' 271.5 724');
  }
  renderMarshal(0);
  const supervisor = document.createElementNS('http://www.w3.org/2000/svg', 'g');
  supervisor.classList.add('dispatch-supervisor');
  supervisor.setAttribute('transform', 'translate(817 324)');
  supervisor.innerHTML = '<ellipse cx="17" cy="63" rx="9" ry="1.5" fill="#07110c" opacity=".5"/><svg class="supervisor-sprite" width="34" height="66" overflow="hidden"><image href="assets/supervisor-log.webp" width="1774" height="887"/></svg>';
  svg.querySelector('#marshal-layer').append(supervisor);
  const supervisorSprite = supervisor.querySelector('.supervisor-sprite');
  let recordedTruck = '';
  let recordingStarted = -Infinity;
  function renderSupervisor(time) {
    // Watch an approaching cab, then jot its registration as it passes the exit.
    const passing = traffic.find(vehicle => vehicle.x + 385 > 775 && vehicle.x + 385 < 865);
    if (passing) {
      const identity = passing.index + '-' + passing.journey;
      if (identity !== recordedTruck) {
        recordedTruck = identity;
        recordingStarted = time;
        supervisor.dataset.recordingTruck = identity;
      }
    }
    const elapsed = time - recordingStarted;
    const frame = elapsed < 900 ? 0 : elapsed < 1400 ? 1 : elapsed < 4800 ? 2 + Math.floor((elapsed - 1400) / 400) % 2 : 0;
    const anchors = [219.5, 212, 215, 199];
    supervisor.dataset.logFrame = String(frame);
    supervisor.dataset.activity = frame === 0 ? 'Watching truck registrations' : 'Recording truck number';
    supervisorSprite.setAttribute('viewBox', (frame * 443.5 + anchors[frame] - anchors[0]) + ' ' + (frame === 1 ? 1 : 0) + ' 443.5 887');
  }
  renderSupervisor(0);
  let trafficTime = 0;
  let staffTime = 0;
  function renderTraffic() {
    let gateOpen = false;
    for (const vehicle of traffic) {
      const distance = trafficTime * .06 + vehicle.offset + 220;
      const journey = Math.floor(distance / 1560);
      const x = distance % 1560 - 400;
      if (journey !== vehicle.journey) {
        const palette = palettes[vehicle.index % fleet.length];
        photographVehicle(vehicle, palette);
        vehicle.element.dataset.kind = palette.type;
        vehicle.element.dataset.journey = String(journey);
        vehicle.journey = journey;
      }
      vehicle.x = x;
      vehicle.element.setAttribute('transform', `translate(${x.toFixed(2)} 0)`);
      const wheelAngle = (distance / 14 * 180 / Math.PI) % 360;
      for (const hub of vehicle.hubs) {
        // Native SVG rotation uses the same coordinates as the stationary mask.
        hub.setAttribute('transform', `rotate(${wheelAngle} ${hub.dataset.cx} ${hub.dataset.cy})`);
      }
      // Dispatch status follows approaching traffic.
      if (x > 140 && x < 650) gateOpen = true;
    }
    for (const vehicle of inbound) {
      const distance = trafficTime * .052 + vehicle.offset + 100;
      const journey = Math.floor(distance / 1560);
      const x = 1240 - distance % 1560;
      if (journey !== vehicle.journey) {
        const palette = inboundPalettes[vehicle.index % fleet.length];
        photographVehicle(vehicle, palette);
        vehicle.outer.dataset.kind = palette.type;
        vehicle.outer.dataset.fleet = palette.fleet;
        vehicle.outer.dataset.color = vehicle.element.dataset.color;
        vehicle.outer.dataset.journey = String(journey);
        vehicle.journey = journey;
      }
      vehicle.outer.setAttribute('transform', 'translate(' + x.toFixed(2) + ' 0)');
      const angle = (distance / .84 / 14 * 180 / Math.PI) % 360;
      for (const hub of vehicle.hubs) hub.setAttribute('transform', 'rotate(' + angle + ' ' + hub.dataset.cx + ' ' + hub.dataset.cy + ')');
    }
    scene.classList.toggle('traffic-open', gateOpen);
  }
  renderTraffic();
  let stage = 0;
  let elapsed = 0;
  let speed = 1.5;
  let currentValue = stages[0].value;
  let targetValue = currentValue;
  const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)');
  let paused = reducedMotion.matches;
  const duration = 6200;
  const timeline = document.getElementById('timeline');
  const play = document.getElementById('play');
  const speedButton = document.getElementById('speed');
  const metric = document.getElementById('metric');
  timeline.innerHTML = stages.map((s,i)=>`<button type="button" data-jump="${i}" aria-label="Explore ${s.name}">${s.name}</button>`).join('');
  const stageButtons = [...timeline.querySelectorAll('button')];
  function render() {
    const s = stages[stage];
    scene.dataset.stage = String(stage);
    targetValue = s.value;
    if (paused || reducedMotion.matches) currentValue = targetValue;
    document.getElementById('stage-label').textContent = s.label;
    document.getElementById('unit').textContent = s.unit;
    document.getElementById('metric-caption').textContent = s.caption;
    document.getElementById('stage-pill').textContent = `0${stage+1} / ${s.name}`;
    document.getElementById('story-number').textContent = `0${stage+1}`;
    document.getElementById('story').textContent = s.story;
    document.getElementById('board-label').textContent = s.board;
    document.getElementById('board-value').textContent = s.reading;
    stageButtons.forEach((b,i)=>{
      b.classList.toggle('done',i<stage);
      if(i===stage) b.setAttribute('aria-current','step'); else b.removeAttribute('aria-current');
    });
    metric.textContent = Math.round(currentValue).toLocaleString('en-GB');
  }
  function setPaused(value) {
    paused = value;
    document.body.classList.toggle('paused',paused);
    play.textContent = paused ? '▶ Play' : 'Ⅱ Pause';
    play.setAttribute('aria-pressed',String(paused));
    play.setAttribute('aria-label',paused ? 'Play operations simulation' : 'Pause operations simulation');
  }
  document.querySelectorAll('[data-jump]').forEach(button=>{
    const jump = ()=>{ stage=Number(button.dataset.jump); elapsed=0; render(); };
    button.addEventListener('click',jump);
    if(button.tagName.toLowerCase()!=='button') button.addEventListener('keydown',e=>{if(e.key==='Enter'||e.key===' '){e.preventDefault();jump();}});
  });
  play.addEventListener('click',()=>setPaused(!paused));
  speedButton.addEventListener('click',()=>{speed=speed===1.5?2:1.5;speedButton.textContent=`${speed}× truck speed`;});
  reducedMotion.addEventListener('change',()=>{if(reducedMotion.matches){setPaused(true);currentValue=targetValue;render();}});
  let last = 0;
  function tick(time) {
    const delta = last ? Math.min(time-last,100) : 0;
    last=time;
    if(!paused&&!document.hidden) {
      trafficTime += delta * speed;
      renderTraffic();
      // Truck acceleration never changes the pace of people or finance stages.
      staffTime += delta;
      renderWorkers(staffTime);
      renderMarshal(staffTime);
      renderSupervisor(staffTime);
      elapsed+=delta;
      if(elapsed>=duration){elapsed=0;stage=(stage+1)%stages.length;render();}
      currentValue += (targetValue-currentValue)*Math.min(delta/180,1);
      if(Math.abs(targetValue-currentValue)<1) currentValue=targetValue;
      metric.textContent=Math.round(currentValue).toLocaleString('en-GB');
    }
    stageButtons[stage].style.setProperty('--progress',`${elapsed/duration*100}%`);
    requestAnimationFrame(tick);
  }
  setPaused(paused);render();requestAnimationFrame(tick);
})();

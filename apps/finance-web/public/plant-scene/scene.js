/* Decorative simulation only. Values never represent live financial records. */
(() => {
  'use strict';
  // Shown once its pictures are in (or after five seconds regardless), so it fades in whole instead of piece by piece.
  const show = () => document.documentElement.classList.add('ready');
  if (document.readyState === 'complete') show();
  else { window.addEventListener('load', show, { once: true }); setTimeout(show, 5000); }
  const backgroundMode = new URLSearchParams(window.location.search).get('background') === '1';
  if (backgroundMode) {
    document.documentElement.classList.add('background-mode');
  }

  const scene = document.getElementById('scene');
  const stages = [
    { name: 'Loading', label: 'Truck loading', value: 640, unit: 'bags loaded', caption: '32.00 tonnes · Grade 42.5R · Bagged cement', story: 'Bags are counted onto the truck against the loading slip.', board: 'LOADING', reading: '640 BAGS' },
    { name: 'Weighbridge', label: 'On the weighbridge', value: 32000, unit: 'kg net', caption: 'Gross 46,800 kg − Tare 14,800 kg', story: 'Gross minus tare gives the net weight that is billed.', board: 'WEIGHED', reading: '32 000 KG' },
    { name: 'Dispatch', label: 'Leaving the gate', value: 32, unit: 'tonnes dispatched', caption: 'Delivery DN-00482', story: 'The gate checks the slip and the truck leaves.', board: 'DISPATCHED', reading: 'DN-00482' },
    { name: 'Invoice', label: 'Invoice raised', value: 54400, unit: 'GH₵ invoiced', caption: 'Illustrative invoice · 640 bags × GH₵ 85', story: 'The delivered quantity is invoiced at the agreed price.', board: 'INVOICED', reading: 'GH₵ 54 400' },
    { name: 'Payment', label: 'Payment received', value: 54400, unit: 'GH₵ received', caption: 'Illustrative bank transfer · Receipt recorded', story: 'The customer’s payment is receipted against the invoice.', board: 'RECEIVED', reading: 'GH₵ 54 400' },
    { name: 'Reconciled', label: 'Bank reconciled', value: 0, unit: 'GH₵ outstanding', caption: 'Payment matched · Invoice settled', story: 'The bank line is matched and the invoice is settled.', board: 'RECONCILED', reading: 'ALL MATCHED' }
  ];
  scene.innerHTML = `<svg viewBox="0 0 900 430" role="group" aria-labelledby="plant-title plant-desc">
    <title id="plant-title">Golden Cement factory operations illustration</title>
    <desc id="plant-desc">Golden Cement factory at blue hour with helmeted operators, an engineer and maintenance staff walking along the loading-bay walkway, behind two continuous lanes of trucks: empty flatbeds and bulk tankers heading for pickup, and bagged and bulk cement deliveries departing past a side-facing helmeted traffic marshal beckoning drivers forward and a supervisor logging departing truck registrations in a protected area behind a reflective barrier with amber and red warning lamps.</desc>
    <defs><linearGradient id="factory-gold" x2="0" y2="1"><stop stop-color="#f6e4ab"/><stop offset=".5" stop-color="#e1bb65"/><stop offset="1" stop-color="#b68b3e"/></linearGradient><symbol id="golden-cement-wordmark" viewBox="0 0 713.2 128"><image href="assets/golden-cement-eagle.webp?v=20261204" x="0" y="0" width="128.4" height="128"/><path d="M187.5 50V59.4Q186.2 61.1 183.5 62.9Q180.7 64.6 177 65.7Q173.2 66.8 168.6 66.8Q162.1 66.8 157.2 64.2Q152.4 61.7 149.7 57Q147 52.4 147 45.9Q147 39.6 149.6 34.9Q152.3 30.3 157.2 27.7Q162.2 25.2 168.9 25.2Q172 25.2 175 25.6Q178 26.1 180.5 26.8Q183 27.4 184.7 28.3L184.8 38.1H184.3Q183.2 34.2 181.2 31.9Q179.1 29.6 176.4 28.6Q173.7 27.6 170.6 27.6Q166 27.6 162.8 29.9Q159.6 32.1 157.9 36.3Q156.3 40.5 156.3 46.3Q156.3 51.8 157.8 55.9Q159.3 59.9 162.2 62.2Q165.1 64.4 169.3 64.4Q171.5 64.4 173.4 63.7Q175.4 63.1 176.8 61.8Q178.3 60.5 178.9 58.7L179 50Q179 47.4 176.1 47.4H175.2V46.9H191.2V47.4H190.4Q187.4 47.4 187.5 50Z M220 25.2Q226.9 25.2 231.9 27.7Q237 30.3 239.7 34.9Q242.5 39.6 242.5 46Q242.5 52.4 239.7 57.1Q237 61.7 231.9 64.3Q226.9 66.8 220 66.8Q213.1 66.8 208.1 64.3Q203 61.7 200.3 57.1Q197.5 52.4 197.5 46Q197.5 39.6 200.3 34.9Q203 30.3 208.1 27.7Q213.1 25.2 220 25.2ZM220 64.4Q224 64.4 227 62.1Q229.9 59.9 231.5 55.8Q233.1 51.7 233.1 46Q233.1 40.3 231.5 36.2Q229.9 32.1 227 29.9Q224 27.6 220 27.6Q216 27.6 213.1 29.9Q210.1 32.1 208.5 36.2Q206.9 40.3 206.9 46Q206.9 51.7 208.5 55.8Q210.1 59.9 213.1 62.1Q216 64.4 220 64.4Z M261.8 26V66H253.2V26ZM276.8 63.5 278.2 66H261.6V63.5ZM281 54.3 278.4 66H267.2L269.2 63.5Q272.1 63.5 274.3 62.4Q276.5 61.3 278 59.2Q279.6 57.1 280.5 54.3ZM253.4 61.8V66H248.8V65.4Q248.8 65.4 249.2 65.4Q249.5 65.4 249.5 65.4Q251 65.4 252.1 64.4Q253.1 63.3 253.2 61.8ZM253.4 30.2H253.2Q253.1 28.7 252.1 27.6Q251 26.6 249.5 26.6Q249.5 26.6 249.2 26.6Q248.8 26.6 248.8 26.6V26H253.4ZM261.6 30.2V26H266.2V26.6Q266.1 26.6 265.8 26.6Q265.4 26.6 265.4 26.6Q263.9 26.6 262.9 27.6Q261.8 28.7 261.8 30.2Z M307 26Q313.8 26 318.7 28.4Q323.6 30.8 326.3 35.3Q328.9 39.8 328.9 46Q328.9 52.2 326.3 56.7Q323.6 61.1 318.7 63.6Q313.8 66 307 66H293.4L293.4 63.6Q295 63.6 296.8 63.6Q298.6 63.6 300.3 63.6Q302 63.6 303.4 63.6Q304.8 63.6 305.5 63.6Q306.3 63.6 306.3 63.6Q310.5 63.6 313.4 61.4Q316.4 59.3 318 55.4Q319.6 51.4 319.6 46Q319.6 40.6 318 36.6Q316.4 32.7 313.4 30.6Q310.4 28.4 306.3 28.4Q306.3 28.4 305.5 28.4Q304.7 28.4 303.2 28.4Q301.8 28.4 300.1 28.4Q298.3 28.4 296.4 28.4Q294.5 28.4 292.8 28.4V26ZM299.2 26V66H290.7V26ZM290.8 61.8V66H286.3V65.4Q286.3 65.4 286.6 65.4Q287 65.4 287 65.4Q288.5 65.4 289.6 64.4Q290.6 63.3 290.7 61.8ZM290.8 30.2H290.7Q290.7 28.7 289.6 27.6Q288.5 26.6 287 26.6Q287 26.6 286.7 26.6Q286.3 26.6 286.3 26.6L286.3 26H290.8Z M348 26V66H339.4V26ZM363.1 63.5 364.5 66H347.8V63.5ZM361 45.1V47.5H347.8V45.1ZM363.8 26V28.5H347.8V26ZM367.3 54.3 364.6 66H353.4L355.5 63.5Q358.3 63.5 360.5 62.4Q362.7 61.3 364.3 59.2Q365.8 57.1 366.7 54.3ZM361 47.4V52.9H360.4V52.4Q360.4 50.3 359 48.9Q357.6 47.5 355.6 47.5V47.4ZM361 39.7V45.2H355.6V45.1Q357.6 45 359 43.6Q360.4 42.2 360.4 40.1V39.7ZM363.8 28.3V34.9H363.2V34.3Q363.2 31.6 361.6 30.1Q360.1 28.5 357.4 28.4V28.3ZM363.8 25V26.6L356.8 26Q358.1 26 359.5 25.8Q360.9 25.7 362.1 25.4Q363.3 25.2 363.8 25ZM339.6 61.8V66H335V65.4Q335 65.4 335.4 65.4Q335.8 65.4 335.8 65.4Q337.2 65.4 338.3 64.4Q339.4 63.3 339.4 61.8ZM339.6 30.2H339.4Q339.4 28.7 338.3 27.6Q337.2 26.6 335.8 26.6Q335.8 26.6 335.4 26.6Q335 26.6 335 26.6L335 26H339.6Z M377.3 25.1 413.7 59.9 414.4 66.8 377.9 32.1ZM377.5 61.9V66H372.8V65.4Q372.8 65.4 373.3 65.4Q373.8 65.4 373.9 65.4Q375.3 65.4 376.3 64.4Q377.4 63.4 377.4 61.9ZM385.5 61.9Q385.5 63.4 386.6 64.4Q387.6 65.4 389 65.4Q389.1 65.4 389.6 65.4Q390.1 65.4 390.1 65.4V66H385.4V61.9ZM377.3 25.1 385.5 33.9 385.5 66H377.4V32.3Q377.4 29.1 377 27.1Q376.7 25.1 376.7 25.1ZM414.3 26V59.5Q414.3 61.6 414.4 63.3Q414.6 65 414.8 65.9Q414.9 66.8 414.9 66.8H414.4L406.1 57.6V26ZM418.8 26V26.6Q418.8 26.6 418.3 26.6Q417.8 26.6 417.8 26.6Q416.4 26.6 415.3 27.6Q414.3 28.6 414.3 30.1H414.1V26ZM401.5 26H406.3V30.1H406.1Q406.1 28.6 405.1 27.6Q404.1 26.6 402.6 26.6Q402.6 26.6 402.1 26.6Q401.6 26.6 401.5 26.6Z M481.2 49.3 481.7 59.2Q480.5 61.3 478.3 63Q476.2 64.7 473.1 65.8Q470 66.8 465.7 66.8Q458.7 66.7 453.5 64.3Q448.2 61.8 445.4 57.1Q442.5 52.5 442.5 45.9Q442.5 39.5 445.3 34.9Q448.1 30.2 453.4 27.7Q458.6 25.2 465.9 25.2Q470.4 25.2 474 26.1Q477.6 27 480.1 28.3L480.2 38.1H479.7Q478.1 32.5 474.6 30Q471.1 27.6 466.4 27.6Q461.9 27.6 458.6 29.8Q455.4 32 453.6 36.1Q451.8 40.2 451.8 45.8Q451.8 51.5 453.5 55.6Q455.2 59.7 458.3 62Q461.4 64.3 465.7 64.4Q470.1 64.4 473.1 63Q476.1 61.5 478 58.2Q479.8 54.9 480.7 49.3Z M502.3 26V66H493.7V26ZM517.4 63.5 518.7 66H502.1V63.5ZM515.2 45.1V47.5H502.1V45.1ZM518.1 26V28.5H502.1V26ZM521.5 54.3 518.9 66H507.7L509.8 63.5Q512.6 63.5 514.8 62.4Q517 61.3 518.5 59.2Q520.1 57.1 521 54.3ZM515.2 47.4V52.9H514.7V52.4Q514.7 50.3 513.3 48.9Q511.9 47.5 509.9 47.5V47.4ZM515.2 39.7V45.2H509.9V45.1Q511.9 45 513.3 43.6Q514.7 42.2 514.7 40.1V39.7ZM518.1 28.3V34.9H517.5V34.3Q517.5 31.6 515.9 30.1Q514.4 28.5 511.7 28.4V28.3ZM518.1 25V26.6L511.1 26Q512.3 26 513.7 25.8Q515.1 25.7 516.3 25.4Q517.5 25.2 518.1 25ZM493.9 61.8V66H489.3V65.4Q489.3 65.4 489.7 65.4Q490 65.4 490 65.4Q491.5 65.4 492.6 64.4Q493.6 63.3 493.7 61.8ZM493.9 30.2H493.7Q493.7 28.7 492.6 27.6Q491.5 26.6 490 26.6Q490 26.6 489.7 26.6Q489.3 26.6 489.3 26.6L489.3 26H493.9Z M570.2 25.2 570.6 31.4 553.6 60.8Q553.6 60.8 553.1 61.8Q552.5 62.8 552 64.3Q551.5 65.7 551.4 67.1H550.9L548.6 62.2ZM531.4 61.8V66H525.1V65.4Q525.1 65.4 525.6 65.4Q526 65.4 526 65.4Q527.5 65.4 528.7 64.5Q529.9 63.5 530.2 61.8ZM533.9 62.7Q533.9 62.8 533.9 62.9Q533.9 62.9 533.9 63Q533.9 63.9 534.6 64.7Q535.3 65.5 536.2 65.5H537.1V66H533.5V62.7ZM534.9 25.2H535.4L537.4 30.9L533.6 66H529.6ZM535.4 25.2 554.1 55.9 550.9 67.1 534 38.7ZM570.7 25.2 576.1 66H566.9L564 39.7L570.2 25.2ZM574.3 61.8H575.6Q575.9 63.5 577 64.5Q578.2 65.4 579.7 65.4Q579.7 65.4 580.2 65.4Q580.6 65.4 580.7 65.4V66H574.3ZM566.6 62.7H567V66H563.5V65.5H564.4Q565.3 65.5 565.9 64.7Q566.6 63.9 566.6 63Q566.6 62.9 566.6 62.9Q566.6 62.8 566.6 62.7Z M598 26V66H589.4V26ZM613.1 63.5 614.5 66H597.8V63.5ZM611 45.1V47.5H597.8V45.1ZM613.8 26V28.5H597.8V26ZM617.3 54.3 614.6 66H603.4L605.5 63.5Q608.3 63.5 610.5 62.4Q612.7 61.3 614.3 59.2Q615.8 57.1 616.7 54.3ZM611 47.4V52.9H610.4V52.4Q610.4 50.3 609 48.9Q607.6 47.5 605.6 47.5V47.4ZM611 39.7V45.2H605.6V45.1Q607.6 45 609 43.6Q610.4 42.2 610.4 40.1V39.7ZM613.8 28.3V34.9H613.2V34.3Q613.2 31.6 611.6 30.1Q610.1 28.5 607.4 28.4V28.3ZM613.8 25V26.6L606.8 26Q608.1 26 609.5 25.8Q610.9 25.7 612.1 25.4Q613.3 25.2 613.8 25ZM589.6 61.8V66H585V65.4Q585 65.4 585.4 65.4Q585.8 65.4 585.8 65.4Q587.2 65.4 588.3 64.4Q589.4 63.3 589.4 61.8ZM589.6 30.2H589.4Q589.4 28.7 588.3 27.6Q587.2 26.6 585.8 26.6Q585.8 26.6 585.4 26.6Q585 26.6 585 26.6L585 26H589.6Z M627.3 25.1 663.7 59.9 664.4 66.8 627.9 32.1ZM627.5 61.9V66H622.8V65.4Q622.8 65.4 623.3 65.4Q623.8 65.4 623.9 65.4Q625.3 65.4 626.3 64.4Q627.4 63.4 627.4 61.9ZM635.5 61.9Q635.5 63.4 636.6 64.4Q637.6 65.4 639 65.4Q639.1 65.4 639.6 65.4Q640.1 65.4 640.1 65.4V66H635.4V61.9ZM627.3 25.1 635.5 33.9 635.5 66H627.4V32.3Q627.4 29.1 627 27.1Q626.7 25.1 626.7 25.1ZM664.3 26V59.5Q664.3 61.6 664.4 63.3Q664.6 65 664.8 65.9Q664.9 66.8 664.9 66.8H664.4L656.1 57.6V26ZM668.8 26V26.6Q668.8 26.6 668.3 26.6Q667.8 26.6 667.8 26.6Q666.4 26.6 665.3 27.6Q664.3 28.6 664.3 30.1H664.1V26ZM651.5 26H656.3V30.1H656.1Q656.1 28.6 655.1 27.6Q654.1 26.6 652.6 26.6Q652.6 26.6 652.1 26.6Q651.6 26.6 651.5 26.6Z M696.4 26.2V66H687.9V26.2ZM710.4 25.9V28.4H673.9V25.9ZM710.4 28.2V34.9L709.9 34.8V34.2Q709.9 31.6 708.3 30Q706.7 28.4 704.1 28.4V28.2ZM710.4 24.9V26.6L703.5 25.9Q704.7 25.9 706.1 25.8Q707.5 25.6 708.7 25.4Q709.9 25.1 710.4 24.9ZM688 61.8V66H683.5V65.4Q683.5 65.4 683.8 65.4Q684.2 65.4 684.2 65.4Q685.7 65.4 686.8 64.4Q687.8 63.3 687.9 61.8ZM696.3 61.8H696.4Q696.5 63.3 697.6 64.4Q698.6 65.4 700.1 65.4Q700.1 65.4 700.5 65.4Q700.8 65.4 700.8 65.4V66H696.3ZM680.3 28.2V28.4Q677.6 28.4 676 30Q674.5 31.6 674.5 34.2V34.8L673.9 34.9V28.2ZM673.9 24.9Q674.5 25.1 675.6 25.4Q676.8 25.6 678.2 25.8Q679.7 25.9 680.9 25.9L673.9 26.6Z" fill="url(#factory-gold)"/><path d="M332.3 93.8V97.5Q331.8 98.1 330.8 98.8Q329.8 99.4 328.4 99.9Q327 100.3 325.2 100.3Q322.7 100.3 320.9 99.3Q319 98.3 318 96.5Q317 94.7 317 92.2Q317 89.8 318 88Q319 86.2 320.9 85.2Q322.8 84.2 325.3 84.2Q326.5 84.2 327.6 84.4Q328.7 84.5 329.7 84.8Q330.6 85.1 331.2 85.5L331.4 89.1H331.2Q330.8 87.6 330 86.8Q329.2 85.9 328.1 85.5Q327.1 85.1 325.8 85.1Q324 85.1 322.7 85.9Q321.4 86.8 320.7 88.5Q320 90.1 320 92.3Q320 94.5 320.7 96.1Q321.3 97.7 322.5 98.6Q323.7 99.4 325.4 99.4Q326.3 99.4 327.1 99.2Q327.9 99 328.5 98.5Q329.1 98 329.5 97.3L329.5 93.8Q329.5 92.8 328.4 92.8H328V92.6H333.8V92.8H333.4Q332.3 92.8 332.3 93.8Z M359 84.5V100H356.1V84.5ZM348.5 84.5V100H345.6V84.5ZM356.3 91.9V92.7H348.2V91.9ZM345.7 98.4V100H343.9V99.8Q343.9 99.8 344.1 99.8Q344.2 99.8 344.2 99.8Q344.8 99.8 345.2 99.4Q345.6 99 345.6 98.4ZM345.7 86.1H345.6Q345.6 85.5 345.2 85.1Q344.8 84.7 344.2 84.7Q344.2 84.7 344.1 84.7Q343.9 84.7 343.9 84.7V84.5H345.7ZM348.4 98.4H348.5Q348.5 99 348.9 99.4Q349.3 99.8 349.9 99.8Q349.9 99.8 350 99.8Q350.1 99.8 350.2 99.8V100H348.4ZM348.4 86.1V84.5H350.2V84.7Q350.1 84.7 350 84.7Q349.9 84.7 349.9 84.7Q349.3 84.7 348.9 85.1Q348.5 85.5 348.5 86.1ZM356.2 98.4V100H354.4V99.8Q354.5 99.8 354.6 99.8Q354.7 99.8 354.7 99.8Q355.3 99.8 355.7 99.4Q356.1 99 356.1 98.4ZM356.2 86.1H356.1Q356.1 85.5 355.7 85.1Q355.3 84.7 354.7 84.7Q354.7 84.7 354.6 84.7Q354.5 84.7 354.4 84.7V84.5H356.2ZM358.9 98.4H359Q359 99 359.4 99.4Q359.8 99.8 360.4 99.8Q360.4 99.8 360.5 99.8Q360.7 99.8 360.7 99.8V100H358.9ZM358.9 86.1V84.5H360.7V84.7Q360.7 84.7 360.5 84.7Q360.4 84.7 360.4 84.7Q359.8 84.7 359.4 85.1Q359 85.5 359 86.1Z M378.8 84.1 385.8 99.9H382.4L377.7 87.8ZM374 98.4Q373.9 98.8 374 99.1Q374.1 99.4 374.3 99.6Q374.6 99.8 374.9 99.8H375.1V100H370.4V99.8Q370.4 99.8 370.5 99.8Q370.6 99.8 370.6 99.8Q371.1 99.8 371.7 99.5Q372.2 99.1 372.6 98.4ZM378.8 84.1 378.9 86.5 373.4 99.9H371.9L377.6 86.8Q377.6 86.7 377.8 86.4Q377.9 86 378.1 85.6Q378.3 85.1 378.4 84.7Q378.6 84.3 378.6 84.1ZM381.3 94.5V95.4H374.7V94.5ZM381.8 98.4H385.2Q385.5 99.1 386.1 99.5Q386.6 99.8 387.1 99.8Q387.1 99.8 387.2 99.8Q387.3 99.8 387.3 99.8V100H380.8V99.8H381Q381.4 99.8 381.8 99.4Q382.1 99 381.8 98.4Z M398.6 84.2 412.4 97.7 412.6 100.3 398.8 86.8ZM398.7 98.4V100H396.8V99.8Q396.8 99.8 397 99.8Q397.2 99.8 397.2 99.8Q397.8 99.8 398.2 99.4Q398.6 99 398.6 98.4ZM401.2 98.4Q401.2 99 401.6 99.4Q402 99.8 402.5 99.8Q402.6 99.8 402.8 99.8Q403 99.8 403 99.8V100H401.1V98.4ZM398.6 84.2 401.2 87 401.2 100H398.6V86.9Q398.6 85.7 398.5 84.9Q398.4 84.2 398.4 84.2ZM412.6 84.5V97.5Q412.6 98.3 412.6 98.9Q412.7 99.6 412.7 99.9Q412.8 100.3 412.8 100.3H412.6L410 97.4V84.5ZM414.3 84.5V84.7Q414.3 84.7 414.1 84.7Q413.9 84.7 413.9 84.7Q413.4 84.7 413 85.1Q412.6 85.5 412.6 86.1H412.5V84.5ZM408.2 84.5H410V86.1H410Q410 85.5 409.6 85.1Q409.2 84.7 408.6 84.7Q408.6 84.7 408.4 84.7Q408.2 84.7 408.2 84.7Z M432.1 84.1 439.1 99.9H435.7L431 87.8ZM427.3 98.4Q427.2 98.8 427.3 99.1Q427.4 99.4 427.6 99.6Q427.9 99.8 428.2 99.8H428.4V100H423.7V99.8Q423.7 99.8 423.8 99.8Q423.9 99.8 423.9 99.8Q424.4 99.8 425 99.5Q425.5 99.1 425.8 98.4ZM432.1 84.1 432.2 86.5 426.7 99.9H425.2L430.9 86.8Q430.9 86.7 431.1 86.4Q431.2 86 431.4 85.6Q431.6 85.1 431.7 84.7Q431.9 84.3 431.9 84.1ZM434.6 94.5V95.4H428V94.5ZM435.1 98.4H438.5Q438.8 99.1 439.4 99.5Q439.9 99.8 440.4 99.8Q440.4 99.8 440.5 99.8Q440.6 99.8 440.6 99.8V100H434.1V99.8H434.3Q434.7 99.8 435.1 99.4Q435.4 99 435.1 98.4Z M469.8 84.5V100H466.9V84.5ZM475.6 99.1 476 100H469.7V99.1ZM477.2 95.7 476.1 100H471.9L472.7 99.1Q473.9 99.1 474.7 98.7Q475.5 98.3 476.1 97.5Q476.6 96.8 477 95.7ZM467 98.4V100H465.2V99.8Q465.2 99.8 465.4 99.8Q465.5 99.8 465.5 99.8Q466.1 99.8 466.5 99.4Q466.9 99 466.9 98.4ZM467 86.1H466.9Q466.9 85.5 466.5 85.1Q466.1 84.7 465.5 84.7Q465.5 84.7 465.4 84.7Q465.2 84.7 465.2 84.7V84.5H467ZM469.7 86.1V84.5H471.5V84.7Q471.4 84.7 471.3 84.7Q471.2 84.7 471.2 84.7Q470.6 84.7 470.2 85.1Q469.8 85.5 469.8 86.1Z M493.4 84.6V100H490.6V84.6ZM498.9 84.5V85.3H485.1V84.5ZM498.9 85.3V87.7L498.7 87.6V87.4Q498.7 86.5 498.1 85.9Q497.6 85.4 496.7 85.3V85.3ZM498.9 84.1V84.7L496.2 84.5Q496.7 84.5 497.2 84.4Q497.8 84.3 498.2 84.3Q498.7 84.2 498.9 84.1ZM490.6 98.4V100H488.9V99.8Q488.9 99.8 489 99.8Q489.2 99.8 489.2 99.8Q489.7 99.8 490.1 99.4Q490.5 99 490.6 98.4ZM493.3 98.4H493.4Q493.4 99 493.8 99.4Q494.2 99.8 494.8 99.8Q494.8 99.8 495 99.8Q495.1 99.8 495.1 99.8V100H493.3ZM487.3 85.3V85.3Q486.4 85.4 485.8 85.9Q485.3 86.5 485.3 87.4V87.6L485.1 87.7V85.3ZM485.1 84.1Q485.3 84.2 485.8 84.3Q486.2 84.3 486.8 84.4Q487.3 84.5 487.8 84.5L485.1 84.7Z M517.4 84.5Q520 84.5 521.9 85.4Q523.7 86.4 524.8 88.1Q525.8 89.9 525.8 92.2Q525.8 94.6 524.8 96.4Q523.7 98.1 521.9 99.1Q520 100 517.4 100H512.3L512.3 99.1Q512.8 99.1 513.4 99.1Q514 99.1 514.7 99.1Q515.4 99.1 516 99.1Q516.5 99.1 516.9 99.1Q517.3 99.1 517.3 99.1Q518.9 99.1 520.1 98.3Q521.4 97.4 522 95.9Q522.7 94.4 522.7 92.2Q522.7 90.1 522 88.6Q521.4 87.1 520.1 86.2Q518.9 85.4 517.3 85.4Q517.3 85.4 516.9 85.4Q516.5 85.4 515.9 85.4Q515.3 85.4 514.6 85.4Q513.9 85.4 513.2 85.4Q512.6 85.4 512.1 85.4V84.5ZM514.1 84.5V100H511.3V84.5ZM511.3 98.4V100H509.5V99.8Q509.5 99.8 509.7 99.8Q509.8 99.8 509.8 99.8Q510.4 99.8 510.8 99.4Q511.2 99 511.3 98.4ZM511.3 86.1H511.3Q511.3 85.5 510.8 85.1Q510.4 84.7 509.8 84.7Q509.8 84.7 509.7 84.7Q509.6 84.7 509.6 84.7L509.5 84.5H511.3Z M537.4 100.2Q536.8 100.2 536.4 99.8Q536 99.3 536 98.7Q536 98.1 536.4 97.7Q536.8 97.3 537.4 97.3Q538 97.3 538.4 97.7Q538.8 98.1 538.8 98.7Q538.8 99.3 538.4 99.8Q538 100.2 537.4 100.2Z" fill="url(#factory-gold)"/><path d="M144.4 92.2H303.9M551.7 92.2H711.2" fill="none" stroke="#e1bb65" stroke-width="1.6" stroke-linecap="round"/></symbol><linearGradient id="photo-shade" x2="0" y2="1"><stop stop-color="#0f0c08" stop-opacity=".1"/><stop offset=".7" stop-color="#0f0c08" stop-opacity="0"/><stop offset="1" stop-color="#0f0c08" stop-opacity=".85"/></linearGradient></defs>
    <image href="assets/plant-blue-hour.webp?v=20261204" x="0" y="-150" width="900" height="600" preserveAspectRatio="xMidYMid slice"/>
    <rect width="900" height="430" fill="url(#photo-shade)"/>
    <g class="factory-brand" role="img" aria-label="Golden Cement manufacturing plant">
      <rect x="421" y="124" width="252" height="54" rx="2" fill="#0c0a07" opacity=".35" transform="translate(1 3)"/>
      <rect x="421" y="124" width="252" height="54" rx="2" fill="#17120b" stroke="#a68b51" stroke-width=".7"/>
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
      <ellipse cx="787" cy="369" rx="82" ry="2" fill="#0c0a07" opacity=".35"/>
      <image class="safety-barrier" href="assets/staff-safety-barrier.webp?v=20261204" x="700" y="319" width="174" height="58"/>
    </g>
    <g id="marshal-layer" aria-hidden="true"></g>
    <g class="photo-status"><rect x="24" y="22" width="185" height="51" rx="7" fill="#1d1607" fill-opacity=".85" stroke="#e4cc9c" stroke-opacity=".2"/><circle cx="39" cy="39" r="3" fill="#e1c792"/><text id="board-label" x="50" y="42" fill="#e4cc9c" font-size="9" letter-spacing="1">LOADING</text><text id="board-value" x="38" y="61" fill="#f2ecd5" font-size="12">640 BAGS</text></g>
    <g class="document"><rect x="574" y="23" width="301" height="52" rx="7" fill="#1d1607" fill-opacity=".85" stroke="#e4cc9c" stroke-opacity=".2"/><text x="591" y="44" font-size="9" fill="#bfb49e" letter-spacing="1">INVOICE / ILLUSTRATIVE</text><text x="591" y="63" font-size="14" fill="#f0ecd5">GH₵ 54,400</text></g>
    <g class="payment"><rect x="681" y="91" width="194" height="34" rx="7" fill="#2d230e" fill-opacity=".9"/><text x="695" y="112" font-size="10" fill="#e8d5ae">✓ PAYMENT RECEIVED</text></g>
    <g class="reconciled"><rect x="681" y="139" width="194" height="34" rx="7" fill="#e0c896"/><text x="695" y="160" font-size="10" fill="#4d3d1e">✓ RECONCILED / GH₵ 0</text></g>
    <text x="24" y="408" font-size="8" letter-spacing="2" fill="#d9cdb5">GOLDEN CEMENT / PICKUP &amp; DISPATCH</text>
  </svg>`;
  const svg = scene.querySelector('svg');
  if (backgroundMode) svg.setAttribute('preserveAspectRatio', 'xMidYMid slice');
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
    const image = `<image href="assets/${palette.file}?v=20261204" x="100" y="267" width="300" height="100"/>`;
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
      vehicle.element.insertAdjacentHTML('beforeend', '<defs><clipPath id="' + roofId + '"><path d="M350 270 L353 270 L375 286 L350 286 Z"/></clipPath></defs><g class="truck-roof-deflector" clip-path="url(#' + roofId + ')" style="filter:' + palette.paintFilter + '"><image href="assets/truck-empty.webp?v=20261204" x="100" y="267" width="300" height="100"/></g>');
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
    element.innerHTML = '<ellipse class="worker-shadow" cx="17" cy="43.4" rx="6" ry=".9" fill="#0c0a07" opacity=".25"/><ellipse class="worker-contact" cx="17" cy="43.1" rx="2.8" ry=".5" fill="#0c0a07" opacity=".65"/><svg class="worker-sprite" width="34" height="46" preserveAspectRatio="none" overflow="hidden"><image href="assets/workers-walk-v2.webp?v=20261204" width="1774" height="887"/></svg>';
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
  marshal.innerHTML = '<ellipse cx="23" cy="64" rx="11" ry="1.8" fill="#0c0a07" opacity=".5"/><svg class="marshal-sprite" width="34" height="66" overflow="hidden"><defs><clipPath id="marshal-frame-crop"><rect x="0" y="0" width="271.5" height="724"/></clipPath></defs><image href="assets/marshal-beckon-v2.webp?v=20261204" width="2172" height="724" clip-path="url(#marshal-frame-crop)"/></svg>';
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
  supervisor.innerHTML = '<ellipse cx="17" cy="63" rx="9" ry="1.5" fill="#0c0a07" opacity=".5"/><svg class="supervisor-sprite" width="34" height="66" overflow="hidden"><image href="assets/supervisor-log.webp?v=20261204" width="1774" height="887"/></svg>';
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

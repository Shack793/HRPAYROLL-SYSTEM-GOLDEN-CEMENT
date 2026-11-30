/* Decorative simulation only. Values never represent live financial records. */
(() => {
  'use strict';
  const backgroundMode = new URLSearchParams(window.location.search).get('background') === '1';
  if (backgroundMode) {
    document.documentElement.classList.add('background-mode');
  }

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
    <defs><linearGradient id="factory-gold" x2="0" y2="1"><stop stop-color="#f6e4ab"/><stop offset=".5" stop-color="#e1bb65"/><stop offset="1" stop-color="#b68b3e"/></linearGradient><symbol id="golden-cement-wordmark" viewBox="-8.6 13.8 496.5 127.8"><path d="M8.2 137.6Q2.3 137.6 -1.15 135.4Q-4.6 133.2 -4.6 129.8Q-4.6 126.6 -2.2 123.8Q0.2 121 4.05 118.75Q7.9 116.5 12.45 114.75Q17 113 21.35 111.85Q25.7 110.7 29 110.3Q32.1 109.8 35.85 109.5Q39.6 109.2 43.45 108.95Q47.3 108.7 50.4 108.7Q54.1 102.4 56.45 96.8Q58.8 91.2 60.6 83.9L61 82.3Q59.1 84.1 55.65 86.65Q52.2 89.2 47.65 91.75Q43.1 94.3 37.95 96Q32.8 97.7 27.4 97.7Q20.3 97.7 15.15 94.3Q10 90.9 7.25 84.85Q4.5 78.8 4.5 70.9Q4.5 66.2 5.7 60.85Q6.9 55.5 9.6 49.9Q6.5 46.7 4.75 42.8Q3 38.9 3 34.8Q3 31.2 4.5 27.65Q6 24.1 9.2 20.8Q10.1 19.8 10.9 19.8Q11.3 19.8 11.3 20.2Q11.3 20.8 10.6 21.6Q8.3 24.4 7.2 27.5Q6.1 30.6 6.1 33.7Q6.1 37.2 7.45 40.6Q8.8 44 11.3 46.9Q13.9 41.4 18.45 36.2Q23 31 29.1 26.85Q35.2 22.7 42.4 20.25Q49.6 17.8 57.4 17.8Q67.8 17.8 73.85 22.3Q79.9 26.8 79.9 35.9Q79.9 40.2 77.55 44.5Q75.2 48.8 70.45 52.4Q65.7 56 58.65 58.2Q51.6 60.4 42.3 60.6Q35 60.7 27.9 58.75Q20.8 56.8 15.9 53.6Q13.4 58.9 12.25 63.95Q11.1 69 11.1 73.4Q11.1 83.5 16.05 88.8Q21 94.1 29.3 94.1Q33.8 94.1 38.35 92.75Q42.9 91.4 46.8 89.2Q50.7 87 53.45 84.55Q56.2 82.1 57.1 80Q59.4 74.8 61.65 72.75Q63.9 70.7 65.7 70.7Q67.2 70.7 68.25 72.05Q69.3 73.4 69 75.7Q68 84 64.45 91.8Q60.9 99.6 55.3 108.7Q62.1 108.8 67.55 109.45Q73 110.1 77.4 111.2Q78.6 111.5 79.05 111.95Q79.5 112.4 79.5 112.7Q79.5 113.4 78.3 113.4Q77.7 113.4 76.6 113.1Q74.3 112.5 70.5 112.05Q66.7 111.6 62.35 111.4Q58 111.2 54 111.2Q49.8 117.2 44.05 122.05Q38.3 126.9 31.85 130.4Q25.4 133.9 19.25 135.75Q13.1 137.6 8.2 137.6ZM39.6 57.6Q46.4 57.6 52.8 55.8Q59.2 54 64.3 50.8Q69.4 47.6 72.45 43.35Q75.5 39.1 75.5 34.3Q75.5 29.9 73.05 26.75Q70.6 23.6 66.8 21.9Q63 20.2 58.7 20.2Q51.9 20.2 45.7 22.8Q39.5 25.4 34.2 29.75Q28.9 34.1 24.55 39.6Q20.2 45.1 17.2 50.9Q21.3 54 27.15 55.8Q33 57.6 39.6 57.6ZM8 135Q11.9 135 17.2 133.45Q22.5 131.9 28.3 128.9Q34.1 125.9 39.45 121.5Q44.8 117.1 48.8 111.4Q44 111.5 39.35 111.85Q34.7 112.2 30.1 113Q27.6 113.4 23.95 114.5Q20.3 115.6 16.4 117.3Q12.5 119 9.05 121.1Q5.6 123.2 3.45 125.6Q1.3 128 1.3 130.5Q1.3 132.3 2.85 133.65Q4.4 135 8 135Z M82.1 100Q78 100 76.05 97.05Q74.1 94.1 74.1 89.9Q74.1 86 75.6 81.8Q77.2 77.2 80.05 73.4Q82.9 69.6 86.35 67.25Q89.8 64.9 93.2 64.9Q97.3 64.9 99.25 67.7Q101.2 70.5 101.2 74.8Q101.2 77.8 100.2 81.1Q99.2 84.4 97.5 87.6Q98.8 88.9 101.2 88.9Q104 88.9 106 87.1Q108 85.3 109.9 80.7Q111.1 80.7 111.1 81.6Q109.2 86.2 106.75 88.35Q104.3 90.5 100.5 90.4Q98.2 90.4 96.7 89.1Q93.9 93.7 90.05 96.85Q86.2 100 82.1 100ZM83.5 97.8Q85.8 97.8 88.1 95.85Q90.4 93.9 92.3 91.4Q94.2 88.9 95 87.1Q93.4 84.2 93.15 82.75Q92.9 81.3 92.9 80.6Q92.9 78.7 93.9 77.7Q94.9 76.7 95.9 76.7Q97.3 76.7 98.3 77.9Q98.5 76.8 98.6 75.85Q98.7 74.9 98.7 74Q98.7 71.4 97.75 69.75Q96.8 68.1 94.8 68.1Q92.7 68.1 90.4 69.9Q88.1 71.7 86.05 74.7Q84 77.7 82.5 81.4Q81.2 84.5 80.5 87.25Q79.8 90 79.8 92.3Q79.8 94.8 80.7 96.3Q81.6 97.8 83.5 97.8Z M114.6 100.3Q110.9 100.3 109.15 98.05Q107.4 95.8 107.4 92.7Q107.4 89.5 108.3 86.1Q109.2 82.7 109.9 80.4Q111.5 74.8 113.95 68.45Q116.4 62.1 119.35 55.95Q122.3 49.8 125.2 44.9Q127.5 41 130.15 39.05Q132.8 37.1 134.8 37.1Q136.4 37.1 137.35 38.25Q138.3 39.4 138.3 41.7Q138.3 43.3 137.75 45.5Q137.2 47.7 135.9 50.5Q132.4 58.3 127.55 66.1Q122.7 73.9 115.3 80.7Q114.1 83.5 113.3 86.7Q112.5 89.9 112.5 91.9Q112.5 98.1 116.7 98.1Q119.9 98.1 123.8 93.45Q127.7 88.8 131.2 80.7Q131.6 80.7 132 80.85Q132.4 81 132.4 81.6Q131.3 84.3 129.65 87.55Q128 90.8 125.85 93.7Q123.7 96.6 120.9 98.45Q118.1 100.3 114.6 100.3ZM116.1 77.5Q119.7 73.8 123.1 68.95Q126.5 64.1 129.45 58.85Q132.4 53.6 134.4 48.9Q135.1 47.4 135.55 45.6Q136 43.8 136 42.6Q136 41.2 135.3 41.2Q134.9 41.2 134.1 41.95Q133.3 42.7 132 44.5Q130.1 47 127.85 51.3Q125.6 55.6 123.3 60.5Q121 65.4 119.1 69.95Q117.2 74.5 116.1 77.5Z M154.1 100Q150.7 100 149.1 97.7Q147.5 95.4 147.5 92.3Q147.5 91.4 147.6 90.45Q147.7 89.5 148 88.5Q146.6 90.7 144.75 93.35Q142.9 96 140.55 97.95Q138.2 99.9 135.3 99.9Q134 99.9 132.35 99.3Q130.7 98.7 129.45 97Q128.2 95.3 128.2 92Q128.2 87.7 130.1 82.9Q132 78.1 135.3 73.85Q138.6 69.6 142.8 66.95Q147 64.3 151.5 64.3Q155.1 64.3 158.3 66.2Q159.8 63.4 161.5 59.95Q163.2 56.5 164.9 53.1Q166.6 49.7 167.9 46.85Q169.2 44 169.9 42.5Q171.4 39 172.75 38.05Q174.1 37.1 176 37.1Q177.1 37.1 178.45 37.35Q179.8 37.6 181.1 37.5Q180.6 38 178.8 40.8Q177 43.6 174.4 48.05Q171.8 52.5 168.85 57.8Q165.9 63.1 163.05 68.65Q160.2 74.2 157.8 79.3Q155.4 84.4 154 88.3Q152.6 92.2 152.6 94.2Q152.6 95.5 153.2 96.45Q153.8 97.4 155.2 97.4Q157.1 97.4 159.1 95.5Q161.1 93.6 162.95 90.75Q164.8 87.9 166.25 85.15Q167.7 82.4 168.4 80.7Q169.6 80.7 169.6 81.6Q168.7 83.7 167.2 86.8Q165.7 89.9 163.7 92.9Q161.7 95.9 159.25 97.95Q156.8 100 154.1 100ZM136 97Q137.4 97 139.5 95.45Q141.6 93.9 144 90.5Q146.8 86.5 150.4 80.5Q154 74.5 157.5 67.8Q156.8 67.2 156 66.9Q155.2 66.6 153.8 66.6Q151.5 66.6 148.75 68.55Q146 70.5 143.25 73.6Q140.5 76.7 138.25 80.3Q136 83.9 134.65 87.25Q133.3 90.6 133.3 93Q133.3 97 136 97Z M175.6 100.4Q171.9 100.4 168.95 98Q166 95.6 166 90.7Q166 86.2 168.2 81.05Q170.4 75.9 173.8 72Q176.7 68.6 180.3 66.4Q183.9 64.2 187.1 64.2Q189.3 64.2 190.9 65.4Q192.6 66.7 192.6 69.1Q192.6 71.6 190.7 74.6Q188.8 77.6 185.3 80.2Q183.8 81.3 181.5 82.3Q179.2 83.3 176.9 83.95Q174.6 84.6 173.1 84.6Q172.6 85.8 172.15 87.8Q171.7 89.8 171.7 91.9Q171.7 94.4 172.7 96.4Q173.7 98.4 176.4 98.4Q179.9 98.4 183.6 96Q187.3 93.6 190.65 90.05Q194 86.5 196.2 83Q197.4 80.4 198.7 77.85Q200 75.3 201.3 72.8Q203.3 69.2 204.7 67.75Q206.1 66.3 208.4 66.3Q209.2 66.3 210.1 66.55Q211 66.8 211.9 66.8Q212.5 66.8 212.8 66.7Q211.4 67.5 209.15 70.65Q206.9 73.8 204.6 77.9Q202.3 82 200.5 85.6Q202.4 83.3 204.5 81Q206.6 78.7 209.1 76.6Q211.5 74.5 214.85 72.25Q218.2 70 221.4 68.5Q224.6 67 226.5 67Q227.2 67 227.5 67.1Q227.5 67.1 226.4 69.05Q225.3 71 223.65 74.15Q222 77.3 220.3 80.85Q218.6 84.4 217.25 87.65Q215.9 90.9 215.5 93.1Q215.2 94.4 215.2 95.5Q215.2 97.1 215.8 97.6Q216.4 98.1 217.1 98.1Q219 98.1 221 96.4Q223 94.7 224.85 92Q226.7 89.3 228.3 86.3Q229.9 83.3 231 80.7Q232.2 80.7 232.2 81.6Q231.1 84.3 229.45 87.55Q227.8 90.8 225.75 93.75Q223.7 96.7 221.2 98.6Q218.7 100.5 215.8 100.5Q213.8 100.5 211.65 99.1Q209.5 97.7 209.5 93.9Q209.5 92.8 209.7 91.55Q209.9 90.3 210.4 88.8Q211.2 86.8 212.3 84.5Q213.4 82.2 215.9 78.2Q216.6 77.1 216.75 76.5Q216.9 75.9 216.9 75.5Q216.9 74.3 215.8 74.3Q214.9 74.3 213.15 75.3Q211.4 76.3 208.8 78.8Q206.3 81.2 202.85 85.6Q199.4 90 194.9 98.6Q194.2 99.9 193.35 100Q192.5 100.1 191 100.2Q190 100.3 189.1 100.4Q188.2 100.5 187.6 100.9Q188.8 98.5 189.95 96.1Q191.1 93.7 192.2 91.4Q188.8 95.1 184.5 97.75Q180.2 100.4 175.6 100.4ZM173.8 82.8Q175.2 82.8 178.5 81.75Q181.8 80.7 184.5 78.4Q187.1 76.1 188.5 73.35Q189.9 70.6 189.9 68.7Q189.9 66.5 188.3 66.5Q187.1 66.5 185 68.1Q182.9 69.7 179.8 73.5Q177.9 75.9 176.2 78.7Q174.5 81.5 173.8 82.8Z M279.3 110.7Q270.2 110.7 263.15 107.05Q256.1 103.4 252.15 96.25Q248.2 89.1 248.2 78.7Q248.2 72.5 249.8 66.3Q251.4 60.1 254.15 54.4Q256.9 48.7 260.3 43.9Q258.8 37.9 258.8 30.9Q258.8 25.6 260 20.8Q260.4 19.4 261.4 19.4Q262.2 19.4 262.1 20.4Q261.8 22.4 261.6 24.65Q261.4 26.9 261.4 30Q261.4 35.8 262.5 41Q263.5 39.7 264.5 38.6Q268.6 34.1 274.2 30.15Q279.8 26.2 286.65 23.8Q293.5 21.4 301.2 21.4Q308.4 21.4 314.4 24.05Q320.4 26.7 324.05 31.65Q327.7 36.6 327.7 43.6Q327.7 48 325.35 52.6Q323 57.2 318.65 61.05Q314.3 64.9 308.15 67.3Q302 69.7 294.4 69.7Q284.4 69.7 276.1 65.3Q267.8 60.9 263.2 51.9Q259.2 59 257.3 66.3Q255.4 73.6 255.4 80.2Q255.4 89.8 258.6 95.8Q261.8 101.8 267.45 104.65Q273.1 107.5 280.4 107.5Q293.4 107.5 303.25 100.95Q313.1 94.4 319.5 80.7Q320.7 80.7 320.7 81.6Q314.5 96.4 303.75 103.55Q293 110.7 279.3 110.7ZM267.5 45.2Q266.2 47 265 48.9Q268.5 57.1 275.7 62.1Q282.9 67.1 293.8 67.1Q300.7 67.1 306.15 65Q311.6 62.9 315.35 59.4Q319.1 55.9 321.1 51.65Q323.1 47.4 323.1 43.1Q323.1 37.8 320.25 33.8Q317.4 29.8 312.5 27.55Q307.6 25.3 301.4 25.3Q295.2 25.3 288.95 27.9Q282.7 30.5 277.15 35Q271.6 39.5 267.5 45.2Z M326.7 100.4Q323 100.4 320.05 98Q317.1 95.6 317.1 90.7Q317.1 86.2 319.3 81.05Q321.5 75.9 324.9 72Q327.8 68.6 331.4 66.4Q335 64.2 338.2 64.2Q340.4 64.2 342 65.4Q343.7 66.7 343.7 69.1Q343.7 71.6 341.8 74.6Q339.9 77.6 336.4 80.2Q334.9 81.3 332.6 82.3Q330.3 83.3 328 83.95Q325.7 84.6 324.2 84.6Q323.7 85.8 323.25 87.8Q322.8 89.8 322.8 91.9Q322.8 94.4 323.8 96.4Q324.8 98.4 327.5 98.4Q331 98.4 334.7 96.05Q338.4 93.7 341.7 90.15Q345 86.6 347.2 83.1Q348.5 80.4 349.8 77.8Q351.1 75.2 352.4 72.7Q354.4 69.1 355.75 67.65Q357.1 66.2 359.4 66.2Q360.2 66.2 361.1 66.45Q362 66.7 362.9 66.7Q363.5 66.7 363.8 66.6Q362.4 67.4 360.2 70.55Q358 73.7 355.7 77.8Q353.4 81.9 351.6 85.5Q353.5 83.2 355.55 80.9Q357.6 78.6 360.1 76.5Q362.3 74.6 364.75 72.35Q367.2 70.1 369.6 68.5Q372 66.9 373.8 66.9Q374.5 66.9 374.7 67Q376.6 67.8 376.6 69.6Q376.6 70.2 376.1 71.4Q374.8 74.8 372.75 78.35Q370.7 81.9 368.9 85.5Q370.4 83.7 372.65 81.1Q374.9 78.5 377.2 76.5Q379.4 74.5 382.8 72.3Q386.2 70.1 389.5 68.5Q392.8 66.9 394.8 66.9Q395.5 66.9 395.8 67Q395.8 67 394.7 68.95Q393.6 70.9 391.95 74.05Q390.3 77.2 388.6 80.75Q386.9 84.3 385.55 87.55Q384.2 90.8 383.8 93Q383.5 94.3 383.5 95.4Q383.5 97 384.1 97.5Q384.7 98 385.4 98Q387.4 98 389.35 96.3Q391.3 94.6 393.2 91.95Q395.1 89.3 396.65 86.3Q398.2 83.3 399.3 80.7Q400.5 80.7 400.5 81.6Q399.4 84.3 397.75 87.55Q396.1 90.8 394 93.7Q391.9 96.6 389.4 98.5Q386.9 100.4 384 100.4Q381.9 100.4 380.05 99Q378.2 97.6 378.2 93.8Q378.2 89.7 380.15 85.6Q382.1 81.5 384.2 78.1Q385.2 76.4 385.2 75.4Q385.2 74.2 384 74.2Q383 74.2 381.25 75.2Q379.5 76.2 376.9 78.7Q375.3 80.2 373.15 82.85Q371 85.5 368.8 88.6Q366.6 91.7 365 94.7Q363.4 97.7 362.9 100Q361.4 100 360.5 98.75Q359.6 97.5 359.6 95.8Q359.6 95.5 359.6 95.2Q359.6 94.9 359.7 94.5Q360.2 91.4 361.3 89.25Q362.4 87.1 363.8 84.2Q364.5 82.9 365.4 81.15Q366.3 79.4 367 77.75Q367.7 76.1 367.7 75Q367.7 74 366.9 74Q366 74 364.55 74.9Q363.1 75.8 361.8 76.95Q360.5 78.1 359.8 78.7Q357.3 81.1 353.75 85.6Q350.2 90.1 346 98.4Q345.4 99.5 344.6 99.75Q343.8 100 342.1 100Q341 100 340.25 100.05Q339.5 100.1 338.7 100.5L343.2 91.5Q339.8 95.2 335.55 97.8Q331.3 100.4 326.7 100.4ZM324.9 82.8Q326.3 82.8 329.6 81.75Q332.9 80.7 335.6 78.4Q338.2 76.1 339.6 73.35Q341 70.6 341 68.7Q341 66.5 339.4 66.5Q338.2 66.5 336.1 68.1Q334 69.7 330.9 73.5Q329 75.9 327.3 78.7Q325.6 81.5 324.9 82.8Z M406.5 100.4Q402.8 100.4 399.85 98Q396.9 95.6 396.9 90.7Q396.9 86.2 399.1 81.05Q401.3 75.9 404.7 72Q407.6 68.6 411.2 66.4Q414.8 64.2 418 64.2Q420.2 64.2 421.8 65.4Q423.5 66.7 423.5 69.1Q423.5 71.6 421.6 74.6Q419.7 77.6 416.2 80.2Q414.7 81.3 412.4 82.3Q410.1 83.3 407.8 83.95Q405.5 84.6 404 84.6Q403.5 85.8 403.05 87.8Q402.6 89.8 402.6 91.9Q402.6 94.4 403.6 96.4Q404.6 98.4 407.3 98.4Q410.8 98.4 414.5 96Q418.2 93.6 421.55 90.05Q424.9 86.5 427.1 83Q428.3 80.4 429.6 77.85Q430.9 75.3 432.2 72.8Q434.2 69.2 435.6 67.75Q437 66.3 439.3 66.3Q440.1 66.3 441 66.55Q441.9 66.8 442.8 66.8Q443.4 66.8 443.7 66.7Q442.3 67.5 440.05 70.65Q437.8 73.8 435.5 77.9Q433.2 82 431.4 85.6Q433.3 83.3 435.4 81Q437.5 78.7 440 76.6Q442.4 74.5 445.75 72.25Q449.1 70 452.3 68.5Q455.5 67 457.4 67Q458.1 67 458.4 67.1Q458.4 67.1 457.3 69.05Q456.2 71 454.55 74.15Q452.9 77.3 451.2 80.85Q449.5 84.4 448.15 87.65Q446.8 90.9 446.4 93.1Q446.1 94.4 446.1 95.5Q446.1 97.1 446.7 97.6Q447.3 98.1 448 98.1Q449.9 98.1 451.9 96.4Q453.9 94.7 455.75 92Q457.6 89.3 459.2 86.3Q460.8 83.3 461.9 80.7Q463.1 80.7 463.1 81.6Q462 84.3 460.35 87.55Q458.7 90.8 456.65 93.75Q454.6 96.7 452.1 98.6Q449.6 100.5 446.7 100.5Q444.7 100.5 442.55 99.1Q440.4 97.7 440.4 93.9Q440.4 92.8 440.6 91.55Q440.8 90.3 441.3 88.8Q442.1 86.8 443.2 84.5Q444.3 82.2 446.8 78.2Q447.5 77.1 447.65 76.5Q447.8 75.9 447.8 75.5Q447.8 74.3 446.7 74.3Q445.8 74.3 444.05 75.3Q442.3 76.3 439.7 78.8Q437.2 81.2 433.75 85.6Q430.3 90 425.8 98.6Q425.1 99.9 424.25 100Q423.4 100.1 421.9 100.2Q420.9 100.3 420 100.4Q419.1 100.5 418.5 100.9Q419.7 98.5 420.85 96.1Q422 93.7 423.1 91.4Q419.7 95.1 415.4 97.75Q411.1 100.4 406.5 100.4ZM404.7 82.8Q406.1 82.8 409.4 81.75Q412.7 80.7 415.4 78.4Q418 76.1 419.4 73.35Q420.8 70.6 420.8 68.7Q420.8 66.5 419.2 66.5Q418 66.5 415.9 68.1Q413.8 69.7 410.7 73.5Q408.8 75.9 407.1 78.7Q405.4 81.5 404.7 82.8Z M482.6 47.2Q481.3 49.1 479.7 52Q478.1 54.9 476.75 57.6Q475.4 60.3 474.7 61.7H483.9Q483.9 62.1 483.55 63Q483.2 63.9 482.2 64.3H473.5Q472.3 67 470.75 70.8Q469.2 74.6 467.75 78.7Q466.3 82.8 465.35 86.35Q464.4 89.9 464.4 92.1Q464.4 95.1 465.2 96.55Q466 98 468.1 98Q470.8 98 473.3 95.35Q475.8 92.7 478.05 88.7Q480.3 84.7 482 80.7Q483.2 80.7 483.2 81.6Q482.1 84.3 480.5 87.5Q478.9 90.7 476.85 93.65Q474.8 96.6 472.25 98.45Q469.7 100.3 466.6 100.3Q462.4 100.3 460.9 97.95Q459.4 95.6 459.4 91.9Q459.4 89.2 460.4 85.35Q461.4 81.5 462.85 77.4Q464.3 73.3 465.7 69.75Q467.1 66.2 467.9 64.3H461.5Q461.5 63.5 462.2 62.6Q462.9 61.7 463.7 61.7H469Q469.8 60.1 470.85 57.7Q471.9 55.3 473.7 52.4Q475.2 50 477.55 48.6Q479.9 47.2 482.6 47.2Z" fill="url(#factory-gold)"/></symbol><linearGradient id="photo-shade" x2="0" y2="1"><stop stop-color="#081912" stop-opacity=".1"/><stop offset=".7" stop-color="#081912" stop-opacity="0"/><stop offset="1" stop-color="#081912" stop-opacity=".85"/></linearGradient></defs>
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

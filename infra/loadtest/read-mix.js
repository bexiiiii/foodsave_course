// Нагрузочный тест FoodSave: запросы на чтение, как у приложения на главном экране и в карточках.
// Только чтение — данные не меняются. Запуск на самом сервере, мимо nginx, прямо в шлюз:
//
//   docker run --rm --network foodsave_default --cpus=1 -v /opt/foodsave/infra/loadtest:/t \
//     grafana/k6:0.54.0 run -q -e STAGES='[{"target":200,"duration":"5s"},{"target":200,"duration":"40s"}]' /t/read-mix.js
//
// STAGES — ступени ramping-arrival-rate (запросов в секунду). LAT/LNG — точка поиска (по умолчанию Астана).
import http from "k6/http";
import { check } from "k6";

const GW = __ENV.GW || "http://api-gateway:8080/api/v1";
const LAT = __ENV.LAT || "51.128";
const LNG = __ENV.LNG || "71.43";
const pick = (a) => a[Math.floor(Math.random() * a.length)];
// Разные IP в X-Forwarded-For: шлюз считает лимит запросов по IP, как у реальных пользователей.
const ip = () => "10." + (__VU % 250) + "." + Math.floor(Math.random() * 250) + "." + (1 + Math.floor(Math.random() * 250));

export const options = {
  discardResponseBodies: true,
  scenarios: {
    ramp: {
      executor: "ramping-arrival-rate",
      startRate: 25, timeUnit: "1s", preAllocatedVUs: 200, maxVUs: 1500,
      stages: __ENV.STAGES ? JSON.parse(__ENV.STAGES) : [
        { target: 100, duration: "20s" }, { target: 100, duration: "40s" },
        { target: 200, duration: "20s" }, { target: 200, duration: "40s" },
        { target: 300, duration: "20s" }, { target: 300, duration: "40s" },
      ],
    },
  },
};

// Заведения для карточек берём из самого API, чтобы тест работал на любом сервере.
export function setup() {
  const r = http.get(`${GW}/partners/nearby?lat=${LAT}&lng=${LNG}&radius=50000`, { responseType: "text" });
  const ids = (r.json("venues") || []).map((v) => v.id);
  if (!ids.length) throw new Error("no venues near " + LAT + "," + LNG + " — set LAT/LNG");
  return { partners: ids };
}

export default function (data) {
  const r = Math.random();
  const h = { headers: { "X-Forwarded-For": ip() }, tags: {} };
  let res;
  if (r < 0.30) { h.tags.name = "search"; res = http.get(`${GW}/boxes/search?lat=${LAT}&lng=${LNG}&size=20`, h); }
  else if (r < 0.50) { h.tags.name = "partner_boxes"; res = http.get(`${GW}/boxes/by-partner/${pick(data.partners)}`, h); }
  else if (r < 0.65) { h.tags.name = "nearby"; res = http.get(`${GW}/partners/nearby?lat=${LAT}&lng=${LNG}`, h); }
  else if (r < 0.80) { h.tags.name = "partner"; res = http.get(`${GW}/partners/${pick(data.partners)}`, h); }
  else if (r < 0.90) { h.tags.name = "categories"; res = http.get(`${GW}/catalog/categories`, h); }
  else { h.tags.name = "filters"; res = http.get(`${GW}/boxes/filters?lat=${LAT}&lng=${LNG}`, h); }
  check(res, { ok: (x) => x.status >= 200 && x.status < 300 });
}

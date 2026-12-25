import http from "k6/http";
import { check } from "k6";
const base = __ENV.BASE_URL || "http://127.0.0.1:8080";
export const options = {
  scenarios: {
    reads: {
      executor: "constant-arrival-rate",
      rate: Number(__ENV.RATE || 550),
      timeUnit: "1s",
      duration: __ENV.DURATION || "30s",
      preAllocatedVUs: 150,
      maxVUs: 250,
    },
  },
  thresholds: {
    checks: ["rate==1"],
    http_req_failed: ["rate==0"],
    dropped_iterations: ["count==0"],
  },
};
export default function () {
  const r = http.get(base + "/api/events/" + (__ENV.SHOW || 1) + "/seats");
  check(r, {
    "valid inventory": (x) =>
      x.status === 200 && x.json("seats").length === Number(__ENV.CAPACITY || 96),
  });
}

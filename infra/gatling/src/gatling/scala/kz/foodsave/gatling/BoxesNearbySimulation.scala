package kz.foodsave.gatling

import io.gatling.core.Predef._
import io.gatling.http.Predef._
import scala.concurrent.duration._

/**
 * Целевой DoD из Phase 3.2:
 *   GET /api/v1/boxes/nearby  — 100 req/sec → p95 < 200ms, success rate > 99%
 *
 * Запуск:
 *   cd infra/gatling
 *   FOODSAVE_BASE_URL=http://staging-api.foodsave.kz ./gradlew gatlingRun
 */
class BoxesNearbySimulation extends Simulation {

  val baseUrl: String = sys.env.getOrElse("FOODSAVE_BASE_URL", "http://localhost:8080")
  val jwt: String = sys.env.getOrElse("FOODSAVE_JWT", "")

  val httpProtocol = http
    .baseUrl(baseUrl)
    .acceptHeader("application/json")
    .userAgentHeader("FoodSave-Gatling/1.0")
    .header("Authorization", "Bearer " + jwt)

  val nearbyScenario = scenario("Boxes nearby - Astana downtown")
    .feed(Iterator.continually(Map(
      "lat" -> (51.1077 + scala.util.Random.nextGaussian() * 0.02),
      "lng" -> (71.4262 + scala.util.Random.nextGaussian() * 0.02),
      "radius" -> 5000
    )))
    .exec(
      http("GET /boxes/nearby")
        .get("/api/v1/boxes/search?lat=#{lat}&lng=#{lng}&radius=#{radius}&size=20")
        .check(status.is(200))
    )

  setUp(
    nearbyScenario.inject(
      rampUsersPerSec(10).to(100).during(60.seconds),
      constantUsersPerSec(100).during(180.seconds)
    )
  )
  .protocols(httpProtocol)
  .assertions(
    global.responseTime.percentile3.lt(200),
    global.successfulRequests.percent.gt(99)
  )
}

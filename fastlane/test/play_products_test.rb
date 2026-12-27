# frozen_string_literal: true

# Run: ruby -Ifastlane/lib fastlane/test/play_products_test.rb (just play-products-test)
require "minitest/autorun"
require "bigdecimal"
require "play_products"

# Records every write; answers reads from in-memory products.
class FakePlayApi
  attr_reader :writes, :one_time, :subscriptions, :conversions

  def initialize(one_time: [], subscriptions: [])
    @one_time = one_time
    @subscriptions = subscriptions
    @writes = []
    @conversions = []
  end

  def package = "com.example.app"
  def list_one_time = @one_time
  def list_subscriptions = @subscriptions

  # Like Play: the input is tax-exclusive, so the euro region gets VAT on top (FR, x1.2), and GB
  # gets the input as is, in pounds.
  def convert(money)
    @conversions << money
    amount = BigDecimal(money["units"]) + (BigDecimal(money["nanos"].to_i) / 1_000_000_000)
    fr = PlayProducts.money({ "currency" => "EUR", "amount" => (amount * BigDecimal("1.2")).round(2).to_s("F") })
    {
      "convertedRegionPrices" => {
        "US" => { "regionCode" => "US", "price" => { "currencyCode" => "USD", "units" => "3", "nanos" => 490_000_000 } },
        "FR" => { "regionCode" => "FR", "price" => fr },
        "GB" => { "regionCode" => "GB", "price" => money.merge("currencyCode" => "GBP") }
      },
      "convertedOtherRegionsPrice" => { "usdPrice" => { "currencyCode" => "USD", "units" => "3" } },
      "regionVersion" => { "version" => "2025/03" }
    }
  end

  # Play returns a new product with its purchase options in draft and its regions version.
  def create_one_time(body, version)
    @writes << [:create_one_time, body, version]
    options = body["purchaseOptions"].map { |o| o.merge("state" => "DRAFT") }
    @one_time += [body.merge("purchaseOptions" => options, "regionsVersion" => { "version" => version })]
  end

  def patch_one_time(id, body, mask, version)
    @writes << [:patch_one_time, id, body, mask, version]
    @one_time = @one_time.map { |p| p["productId"] == id ? body : p }
  end

  def activate_purchase_option(id, option)
    @writes << [:activate_purchase_option, id, option]
    @one_time = @one_time.map do |p|
      next p unless p["productId"] == id

      p.merge("purchaseOptions" => p["purchaseOptions"].map { |o| o["purchaseOptionId"] == option ? o.merge("state" => "ACTIVE") : o })
    end
  end

  def create_subscription(body, version)
    @writes << [:create_subscription, body, version]
    @subscriptions += [body.merge("basePlans" => body["basePlans"].map { |b| b.merge("state" => "DRAFT") })]
  end

  def patch_subscription(id, body, mask, version)
    @writes << [:patch_subscription, id, mask, version]
    @subscriptions = @subscriptions.map { |s| s["productId"] == id ? body : s }
  end

  def activate_base_plan(id, plan)
    @writes << [:activate_base_plan, id, plan]
    @subscriptions = @subscriptions.map do |s|
      next s unless s["productId"] == id

      s.merge("basePlans" => s["basePlans"].map { |b| b["basePlanId"] == plan ? b.merge("state" => "ACTIVE") : b })
    end
  end
end

class PlayProductsTest < Minitest::Test
  TIP = {
    "id" => "tip_2",
    "price" => { "currency" => "EUR", "amount" => "2.00" },
    "listings" => { "en-US" => { "name" => "Tip: €2", "description" => "A tip." } }
  }.freeze
  PLUS = {
    "id" => "plus",
    "listings" => { "en-US" => { "title" => "Plus", "benefits" => ["Perks"], "description" => "Extra perks." } },
    "base_plans" => [
      { "id" => "monthly", "period" => "P1M", "price" => { "currency" => "EUR", "amount" => "2.99" } }
    ]
  }.freeze
  SPEC = { "prices_include_tax" => 0.20, "one_time" => [TIP], "subscriptions" => [PLUS] }.freeze

  def run_lane(api, apply: false, activate: false, reprice: false, spec: SPEC)
    lines = []
    differ = PlayProducts.run(spec, api, apply: apply, activate: activate, reprice: reprice, say: ->(l) { lines << l })
    [differ, lines]
  end

  def eur(amount) = PlayProducts.money({ "currency" => "EUR", "amount" => amount })
  def gbp(amount) = PlayProducts.money({ "currency" => "GBP", "amount" => amount })

  # Play's answer for a file price, converted the way the lane asks for it (pre-tax).
  def conversion(price, rate = BigDecimal("0.20"))
    FakePlayApi.new.convert(PlayProducts.money(PlayProducts.pre_tax(price, rate)))
  end

  # Play's answer for the file price itself, as the lane asked before the fix.
  def tax_exclusive_conversion(price)
    FakePlayApi.new.convert(PlayProducts.money(price))
  end

  # An existing product as Play lists it, purchase options in the given state.
  def console_product(product, state, **changes)
    body = PlayProducts.one_time_body(product, "com.example.app", conversion(product["price"]))
    options = body["purchaseOptions"].map { |o| o.merge("state" => state) }
    body.merge("purchaseOptions" => options, "regionsVersion" => { "version" => "2025/01" }).merge(changes)
  end

  def test_money
    assert_equal({ "currencyCode" => "EUR", "units" => "29", "nanos" => 990_000_000 },
                 PlayProducts.money({ "currency" => "EUR", "amount" => "29.99" }))
    assert_equal "EUR 2.99", PlayProducts.price_text({ "currencyCode" => "EUR", "units" => "2", "nanos" => 990_000_000 })
    assert_equal "EUR 2.00", PlayProducts.price_text({ "currency" => "EUR", "amount" => "2" })
    # Play leaves out a zero field: a price under 1 has no units, a round one no nanos.
    assert_equal "USD 0.99", PlayProducts.price_text({ "currencyCode" => "USD", "nanos" => 990_000_000 })
    assert_equal "JPY 320.00", PlayProducts.price_text({ "currencyCode" => "JPY", "units" => "320" })
  end

  def test_placeholders
    spec = { "one_time" => [TIP], "subscriptions" => [PLUS.merge("base_plans" => [
      { "id" => "monthly", "price" => { "placeholder" => true } }
    ])] }
    assert_equal ["plus/monthly"], PlayProducts.placeholders(spec)
  end

  def test_default_run_prints_the_diff_and_writes_nothing
    api = FakePlayApi.new
    differ, lines = run_lane(api)
    assert_equal 2, differ
    assert_equal "create    one-time tip_2: EUR 2.00, 1 languages, inactive (activate:true to sell it)", lines[0]
    assert_match(/\Acreate    subscription plus: monthly P1M EUR 2.99;/, lines[1])
    assert_equal "nothing written (apply:true writes)", lines.last
    assert_empty api.writes
  end

  def test_apply_creates_then_a_second_run_is_unchanged
    api = FakePlayApi.new
    run_lane(api, apply: true)
    assert_equal %i[create_one_time create_subscription], api.writes.map(&:first)
    _, inserted, version = api.writes[0]
    assert_equal "2025/03", version
    assert_equal "tip_2", inserted["productId"]
    assert_equal [{ "languageCode" => "en-US", "title" => "Tip: €2", "description" => "A tip." }], inserted["listings"]
    option = inserted["purchaseOptions"].first
    assert_equal "buy", option["purchaseOptionId"]
    assert_equal true, option.dig("buyOption", "legacyCompatible")
    regions = option["regionalPricingAndAvailabilityConfigs"].to_h { |r| [r["regionCode"], r["price"]] }
    assert_equal %w[FR GB US], regions.keys
    assert_equal eur("2.00"), regions["FR"], "a euro region pays the file price, VAT included"
    assert_equal gbp("1.67"), regions["GB"], "other regions get the conversion of 2.00 / 1.20"
    assert_equal({ "currencyCode" => "EUR", "units" => "2", "nanos" => 0 }, option.dig("newRegionsConfig", "eurPrice"))
    assert_equal "3", option.dig("newRegionsConfig", "usdPrice", "units")
    assert_equal "AVAILABLE", option.dig("newRegionsConfig", "availability")
    refute option.key?("state")
    created = api.writes[1][1]
    assert_equal "2025/03", api.writes[1][2]
    plan = created["basePlans"][0]
    assert_equal %w[FR GB US], plan["regionalConfigs"].map { |r| r["regionCode"] }
    assert_equal eur("2.99"), plan["regionalConfigs"][0]["price"]
    assert_equal gbp("2.49"), plan["regionalConfigs"][1]["price"]
    assert_equal [eur("1.67"), eur("2.49")], api.conversions.first(2), "Play converts the pre-tax prices"
    assert_equal({ "currencyCode" => "EUR", "units" => "2", "nanos" => 990_000_000 }, plan.dig("otherRegionsConfig", "eurPrice"))
    assert_equal "3", plan.dig("otherRegionsConfig", "usdPrice", "units")

    api.writes.clear
    differ, lines = run_lane(api)
    assert_equal 0, differ, lines.inspect
    assert_equal "unchanged one-time tip_2 (a draft (activate:true sells it))", lines[0]
    assert_equal "unchanged subscription plus (monthly is a draft (activate:true sells it))", lines[1]
    assert_empty api.writes

    # A later activate run activates the drafts it created.
    _, lines = run_lane(api, apply: true, activate: true)
    assert_equal "update    one-time tip_2: activate buy", lines[0]
    assert_equal [[:activate_purchase_option, "tip_2", "buy"], [:activate_base_plan, "plus", "monthly"]], api.writes
  end

  def test_activate_never_reactivates_what_a_person_deactivated
    product = console_product(TIP, "INACTIVE")
    sub = PlayProducts.subscription_body(PLUS, "com.example.app", { "monthly" => conversion(PLUS["base_plans"][0]["price"]) })
    sub["basePlans"] = sub["basePlans"].map { |b| b.merge("state" => "INACTIVE") }
    api = FakePlayApi.new(one_time: [product], subscriptions: [sub])
    differ, lines = run_lane(api, apply: true, activate: true)
    assert_equal 0, differ, lines.inspect
    assert_equal "unchanged one-time tip_2 (inactive in the Console, left as is)", lines[0]
    assert_equal "unchanged subscription plus (monthly is inactive in the Console, left as is)", lines[1]
    assert_empty api.writes
  end

  def test_activate_activates_new_base_plans_and_products
    api = FakePlayApi.new
    run_lane(api, apply: true, activate: true)
    assert_equal [:activate_purchase_option, "tip_2", "buy"], api.writes[1]
    assert_equal [:activate_base_plan, "plus", "monthly"], api.writes.last
    differ, lines = run_lane(api)
    assert_equal 0, differ, lines.inspect
    assert_equal ["unchanged one-time tip_2", "unchanged subscription plus"], lines[0, 2]
  end

  def test_price_change_is_printed_and_not_applied_without_reprice
    current = console_product(TIP.merge("price" => { "currency" => "EUR", "amount" => "1.50" }), "ACTIVE")
    api = FakePlayApi.new(one_time: [current])
    differ, lines = run_lane(api, apply: true)
    assert_equal 2, differ
    assert_equal "update    one-time tip_2: price: \"EUR 1.50\" → \"EUR 2.00\"; " \
                 "regional prices: 2 regions, new regions EUR differ (reprice:true changes them)", lines[0]
    assert_match(/not changed without reprice:true/, lines[1])
    refute(api.writes.any? { |w| w.first == :patch_one_time })
  end

  def test_pre_tax
    rate = BigDecimal("0.2")
    assert_equal({ "currency" => "EUR", "amount" => "16.66" }, PlayProducts.pre_tax({ "currency" => "EUR", "amount" => "19.99" }, rate))
    assert_equal "8.33", PlayProducts.pre_tax({ "currency" => "EUR", "amount" => "9.99" }, rate)["amount"]
    assert_equal "1.24", PlayProducts.pre_tax({ "currency" => "EUR", "amount" => "1.49" }, rate)["amount"]
    assert_equal "4.99", PlayProducts.pre_tax({ "currency" => "EUR", "amount" => "4.99" }, PlayProducts.tax_rate({}))["amount"]
    assert_equal rate, PlayProducts.tax_rate({ "prices_include_tax" => 0.2 })
  end

  # A product created before the fix: Play's tax-exclusive conversion of the file price, so
  # France pays 2.40 for a 2.00 product.
  def inflated_tip
    body = PlayProducts.one_time_body(TIP, "com.example.app", tax_exclusive_conversion(TIP["price"]))
    configs = body["purchaseOptions"][0]["regionalPricingAndAvailabilityConfigs"].map do |r|
      r["regionCode"] == "FR" ? r.merge("price" => eur("2.40")) : r
    end
    options = [body["purchaseOptions"][0].merge("state" => "ACTIVE", "regionalPricingAndAvailabilityConfigs" => configs)]
    body.merge("purchaseOptions" => options, "regionsVersion" => { "version" => "2025/01" })
  end

  def test_reprice_diff_prints_every_region_and_writes_nothing
    api = FakePlayApi.new(one_time: [inflated_tip])
    differ, lines = run_lane(api, reprice: true)
    assert_equal 2, differ
    assert_equal "update    one-time tip_2: regional prices: 2 regions differ", lines[0]
    assert_equal "          tip_2 FR: EUR 2.40 → EUR 2.00", lines[1]
    assert_equal "          tip_2 GB: GBP 2.00 → GBP 1.67", lines[2]
    assert_empty api.writes
  end

  def test_reprice_apply_updates_one_time_regions_then_unchanged
    api = FakePlayApi.new(one_time: [inflated_tip])
    run_lane(api, apply: true, reprice: true)
    _, id, patched, mask, version = api.writes.find { |w| w.first == :patch_one_time }
    assert_equal ["tip_2", "purchaseOptions", "2025/03"], [id, mask, version]
    option = patched["purchaseOptions"][0]
    regions = option["regionalPricingAndAvailabilityConfigs"].to_h { |r| [r["regionCode"], r] }
    assert_equal eur("2.00"), regions["FR"]["price"]
    assert_equal gbp("1.67"), regions["GB"]["price"]
    assert_equal "AVAILABLE", regions["FR"]["availability"]
    assert_equal "ACTIVE", option["state"]
    refute(api.writes.any? { |w| w.first == :activate_purchase_option })

    api.writes.clear
    differ, lines = run_lane(api, reprice: true)
    assert_equal 0, differ, lines.inspect # the first run created the subscription
    assert_equal "unchanged one-time tip_2", lines[0]
  end

  def test_reprice_apply_updates_base_plan_prices_for_new_subscribers
    sub = PlayProducts.subscription_body(PLUS, "com.example.app", { "monthly" => tax_exclusive_conversion(PLUS["base_plans"][0]["price"]) })
    sub["basePlans"] = sub["basePlans"].map do |b|
      configs = b["regionalConfigs"].map { |r| r["regionCode"] == "FR" ? r.merge("price" => eur("3.59")) : r }
      b.merge("state" => "ACTIVE", "regionalConfigs" => configs)
    end
    api = FakePlayApi.new(one_time: [console_product(TIP, "ACTIVE")], subscriptions: [sub])
    _, lines = run_lane(api, reprice: true)
    assert_equal "update    subscription plus: monthly regional prices: 2 regions differ", lines[1]
    assert_includes lines, "          plus/monthly FR: EUR 3.59 → EUR 2.99"
    assert_includes lines, "          plus/monthly GB: GBP 2.99 → GBP 2.49"
    assert_empty api.writes

    run_lane(api, apply: true, reprice: true)
    assert_equal [[:patch_subscription, "plus", "basePlans", "2025/03"]], api.writes
    plan = api.subscriptions[0]["basePlans"][0]
    assert_equal "ACTIVE", plan["state"]
    assert_equal eur("2.99"), plan["regionalConfigs"].find { |r| r["regionCode"] == "FR" }["price"]
    assert_equal gbp("2.49"), plan["regionalConfigs"].find { |r| r["regionCode"] == "GB" }["price"]
    assert_equal true, plan["regionalConfigs"][0]["newSubscriberAvailability"]
    assert_equal eur("2.99"), plan.dig("otherRegionsConfig", "eurPrice")

    api.writes.clear
    differ, lines = run_lane(api, reprice: true)
    assert_equal 0, differ, lines.inspect
    assert_empty api.writes
  end

  def test_reprice_applies_a_changed_reference_price
    current = console_product(TIP.merge("price" => { "currency" => "EUR", "amount" => "1.50" }), "ACTIVE")
    api = FakePlayApi.new(one_time: [current])
    run_lane(api, apply: true, reprice: true)
    _, _, patched, mask, = api.writes.find { |w| w.first == :patch_one_time }
    assert_equal "purchaseOptions", mask
    assert_equal eur("2.00"), patched["purchaseOptions"][0].dig("newRegionsConfig", "eurPrice")
    differ, lines = run_lane(api)
    assert_equal 0, differ, lines.inspect
  end

  def test_without_a_tax_rate_the_file_price_is_converted_as_is
    api = FakePlayApi.new
    run_lane(api, apply: true, spec: SPEC.except("prices_include_tax"))
    assert_equal eur("2.00"), api.conversions.first
    option = api.writes[0][1]["purchaseOptions"][0]
    assert_equal eur("2.00"), option["regionalPricingAndAvailabilityConfigs"].find { |r| r["regionCode"] == "FR" }["price"]
  end

  def test_listing_change_keeps_other_locales_and_status
    current = console_product(TIP, "ACTIVE", "listings" => [
      { "languageCode" => "en-US", "title" => "Old", "description" => "A tip." },
      { "languageCode" => "ja-JP", "title" => "チップ", "description" => "x" }
    ])
    api = FakePlayApi.new(one_time: [current])
    _, lines = run_lane(api, apply: true)
    assert_equal "update    one-time tip_2: name[en-US]: \"Old\" → \"Tip: €2\"", lines[0]
    _, id, patched, mask, version = api.writes.find { |w| w.first == :patch_one_time }
    assert_equal ["tip_2", "listings", "2025/01"], [id, mask, version]
    assert_equal %w[en-US ja-JP], patched["listings"].map { |l| l["languageCode"] }.sort
    assert_equal "Tip: €2", patched["listings"].find { |l| l["languageCode"] == "en-US" }["title"]
    assert_equal current["purchaseOptions"], patched["purchaseOptions"]
    refute(api.writes.any? { |w| w.first == :activate_purchase_option })
  end

  # A product made with the legacy API: its legacy compatible option has region prices only.
  def test_migrated_product_price_comes_from_its_regions
    current = console_product(TIP, "ACTIVE")
    legacy = current["purchaseOptions"][0].reject { |k, _| k == "newRegionsConfig" }.merge("purchaseOptionId" => "legacy-base")
    other = legacy.merge("purchaseOptionId" => "rent", "buyOption" => nil, "regionalPricingAndAvailabilityConfigs" => [])
    current["purchaseOptions"] = [other, legacy]
    differ, lines = run_lane(FakePlayApi.new(one_time: [current]))
    assert_equal 1, differ, lines.inspect # the subscription, created
    assert_equal "unchanged one-time tip_2", lines[0]
    assert_equal "EUR 2.00", PlayProducts.price_text(PlayProducts.one_time_price(current, "EUR"))
    assert_equal "USD 3.49", PlayProducts.price_text(PlayProducts.one_time_price(current, "USD"))
  end

  def test_products_only_in_the_console_are_kept
    other = console_product(TIP.merge("id" => "old_tip"), "ACTIVE")
    _, lines = run_lane(FakePlayApi.new(one_time: [other]), apply: true)
    assert_includes lines, "kept      one-time old_tip: in the Console, not in the file"
  end

  def test_subscription_price_change_and_new_base_plan
    api = FakePlayApi.new
    run_lane(api, apply: true, activate: true)
    yearly = { "id" => "yearly", "period" => "P1Y", "price" => { "currency" => "EUR", "amount" => "29.99" } }
    monthly = PLUS["base_plans"][0].merge("price" => { "currency" => "EUR", "amount" => "3.99" })
    spec = SPEC.merge("subscriptions" => [PLUS.merge("base_plans" => [monthly, yearly])])
    api.writes.clear
    lines = []
    PlayProducts.run(spec, api, apply: true, activate: false, say: ->(l) { lines << l })
    line = lines.find { |l| l.include?("subscription plus") }
    assert_includes line, "new base plans yearly"
    assert_includes line, "monthly price: EUR 2.99 → EUR 3.99 (reprice:true applies it to new subscribers)"
    assert_equal [[:patch_subscription, "plus", "basePlans", "2025/03"]], api.writes
    plans = api.subscriptions[0]["basePlans"]
    assert_equal %w[monthly yearly], plans.map { |b| b["basePlanId"] }
    assert_equal "2", plans[0].dig("otherRegionsConfig", "eurPrice", "units")
  end
end

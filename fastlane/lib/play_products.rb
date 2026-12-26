# frozen_string_literal: true

# The logic of the `android products` lane (fastlane/Fastfile): fastlane/play-products.json
# against what the Play Console has. Pure functions on plain JSON hashes (the REST field names,
# camelCase) plus #run, which talks to an injected API object (PlayProductsApi in production,
# a fake in fastlane/test). Nothing here loads fastlane or the Google client.
#
# Safety rules, kept here so the test covers them:
# - nothing is written without apply; a product is never deleted or deactivated;
# - a product or base plan is activated only with activate;
# - a price change on an existing product is printed in full and never applied (existing
#   subscribers keep their price; change it in the Console when it is meant).
require "bigdecimal"
require "json"

module PlayProducts
  module_function

  def load(path)
    JSON.parse(File.read(path))
  end

  # Prices still marked "placeholder": true (the lane refuses to apply while any is left).
  def placeholders(spec)
    one_time = spec.fetch("one_time", []).select { |p| p.dig("price", "placeholder") }.map { |p| p["id"] }
    plans = spec.fetch("subscriptions", []).flat_map do |s|
      s.fetch("base_plans", []).select { |b| b.dig("price", "placeholder") }.map { |b| "#{s["id"]}/#{b["id"]}" }
    end
    one_time + plans
  end

  # ---- prices

  def money(price)
    value = BigDecimal(price["amount"])
    units = value.fix.to_i
    { "currencyCode" => price["currency"], "units" => units.to_s, "nanos" => ((value - units) * 1_000_000_000).to_i }
  end

  # "EUR 4.99" from a file price or a Play Money.
  def price_text(price)
    return "none" if price.nil?
    return "#{price["currency"]} #{format("%.2f", BigDecimal(price["amount"]))}" if price.key?("amount")

    value = BigDecimal(price["units"].to_s) + (BigDecimal(price["nanos"].to_i) / 1_000_000_000)
    "#{price["currencyCode"]} #{format("%.2f", value)}"
  end

  def same_money?(a, b)
    return false if a.nil? || b.nil?

    a["currencyCode"] == b["currencyCode"] && a["units"].to_i == b["units"].to_i && a["nanos"].to_i == b["nanos"].to_i
  end

  # The EUR and USD prices for regions Play has no price for (or may launch later): the file
  # price itself in its own currency, Play's conversion for the other one.
  def other_regions_prices(price, converted)
    reference = money(price)
    other = converted["convertedOtherRegionsPrice"] || {}
    {
      "eurPrice" => reference["currencyCode"] == "EUR" ? reference : other["eurPrice"],
      "usdPrice" => reference["currencyCode"] == "USD" ? reference : other["usdPrice"]
    }
  end

  # ---- one-time products (monetization.onetimeproducts)
  #
  # A product holds its listings and its purchase options; the lane makes one buy option
  # (PURCHASE_OPTION), legacy compatible so every Billing Library flow can buy it. Its price
  # is per region, from Play's conversion of the file price, and newRegionsConfig holds the
  # file price itself: that is the reference a later run compares against, as for a base plan.
  PURCHASE_OPTION = "buy"

  def one_time_listings(product)
    product["listings"].map { |locale, l| { "languageCode" => locale, "title" => l["name"], "description" => l["description"] } }
  end

  # A new product, priced from Play's conversion of the file price (convertRegionPrices
  # response). Purchase options start as drafts; activate is a separate call.
  def one_time_body(product, package, converted)
    {
      "packageName" => package,
      "productId" => product["id"],
      "listings" => one_time_listings(product),
      "purchaseOptions" => [{
        "purchaseOptionId" => PURCHASE_OPTION,
        "buyOption" => { "legacyCompatible" => true, "multiQuantityEnabled" => false },
        "regionalPricingAndAvailabilityConfigs" => converted.fetch("convertedRegionPrices", {}).values.sort_by { |r| r["regionCode"] }.map do |r|
          { "regionCode" => r["regionCode"], "price" => r["price"], "availability" => "AVAILABLE" }
        end,
        "newRegionsConfig" => other_regions_prices(product["price"], converted).merge("availability" => "AVAILABLE")
      }]
    }
  end

  # The purchase option the price is read from: the legacy compatible buy option (the one a
  # product migrated from the legacy API has), else the first buy option, else the first.
  def main_purchase_option(current)
    options = current["purchaseOptions"] || []
    options.find { |o| o.dig("buyOption", "legacyCompatible") } || options.find { |o| o["buyOption"] } || options.first
  end

  # The price of an existing product in the file's currency: the new regions price, else the
  # first region priced in that currency. nil when the product has neither.
  def one_time_price(current, currency)
    option = main_purchase_option(current) || {}
    reference = option.dig("newRegionsConfig", currency == "USD" ? "usdPrice" : "eurPrice")
    return reference if reference

    (option["regionalPricingAndAvailabilityConfigs"] || [])
      .sort_by { |r| r["regionCode"].to_s }
      .find { |r| r.dig("price", "currencyCode") == currency }&.dig("price")
  end

  # Changes the file asks for on an existing product: [field, old, new] triples. The state is
  # not one of them: an existing product inactive in the Console was made so by a person.
  def one_time_changes(product, current)
    changes = []
    have_price = one_time_price(current, product.dig("price", "currency"))
    changes << ["price", have_price ? price_text(have_price) : "none", price_text(product["price"])] unless same_money?(have_price, money(product["price"]))
    have_listings = (current["listings"] || []).to_h { |l| [l["languageCode"], l] }
    one_time_listings(product).each do |want|
      locale = want["languageCode"]
      have = have_listings[locale] || {}
      changes << ["name[#{locale}]", have["title"], want["title"]] if have["title"] != want["title"]
      changes << ["description[#{locale}]", have["description"], want["description"]] if have["description"] != want["description"]
    end
    changes
  end

  # The patch body: the Console's product with the file's listings merged in (locales only in
  # the Console stay). Sent with the update mask "listings", so prices and states stay.
  def one_time_patch(product, current)
    kept = (current["listings"] || []).reject { |l| product["listings"].key?(l["languageCode"]) }
    current.merge("listings" => kept + one_time_listings(product))
  end

  # Purchase option ids by state: DRAFT (never activated) and INACTIVE (a person deactivated it).
  def purchase_options_in(current, *states)
    (current["purchaseOptions"] || []).select { |o| states.include?(o["state"]) }.map { |o| o["purchaseOptionId"] }
  end

  # ---- subscriptions (monetization.subscriptions)

  def subscription_listings(sub)
    sub["listings"].map do |locale, l|
      { "languageCode" => locale, "title" => l["title"], "benefits" => l["benefits"] || [], "description" => l["description"] }
    end
  end

  # A new base plan, priced from Play's conversion of the file price (convertRegionPrices
  # response). The reference price for other regions is the file price itself, so a later run
  # compares against exactly what the file says.
  def base_plan_body(plan, converted)
    {
      "basePlanId" => plan["id"],
      "autoRenewingBasePlanType" => { "billingPeriodDuration" => plan["period"] },
      "regionalConfigs" => converted.fetch("convertedRegionPrices", {}).values.sort_by { |r| r["regionCode"] }.map do |r|
        { "regionCode" => r["regionCode"], "price" => r["price"], "newSubscriberAvailability" => true }
      end,
      "otherRegionsConfig" => other_regions_prices(plan["price"], converted).merge("newSubscriberAvailability" => true)
    }
  end

  def subscription_body(sub, package, conversions)
    {
      "packageName" => package,
      "productId" => sub["id"],
      "listings" => subscription_listings(sub),
      "basePlans" => sub["base_plans"].map { |plan| base_plan_body(plan, conversions.fetch(plan["id"])) }
    }
  end

  def reference_price(plan_body, currency)
    plan_body.dig("otherRegionsConfig", currency == "USD" ? "usdPrice" : "eurPrice")
  end

  # What differs on an existing subscription.
  # { listings: [[field, old, new]], missing_plans: [ids], prices: [[plan, old, new]],
  #   drafts: [ids never activated], inactive: [ids a person deactivated] }
  def subscription_changes(sub, current)
    have_listings = (current["listings"] || []).to_h { |l| [l["languageCode"], l] }
    listings = subscription_listings(sub).flat_map do |want|
      have = have_listings[want["languageCode"]] || {}
      %w[title description benefits].filter_map do |field|
        old = field == "benefits" ? (have["benefits"] || []) : have[field]
        ["#{field}[#{want["languageCode"]}]", have[field], want[field]] if old != want[field]
      end
    end
    plans = (current["basePlans"] || []).to_h { |b| [b["basePlanId"], b] }
    missing = sub["base_plans"].map { |p| p["id"] }.reject { |id| plans.key?(id) }
    prices = sub["base_plans"].filter_map do |plan|
      have = plans[plan["id"]]
      next if have.nil?

      old = reference_price(have, plan.dig("price", "currency"))
      [plan["id"], old ? price_text(old) : "none", price_text(plan["price"])] unless same_money?(old, money(plan["price"]))
    end
    in_state = ->(state) { sub["base_plans"].map { |p| p["id"] }.select { |id| plans.dig(id, "state") == state } }
    { listings: listings, missing_plans: missing, prices: prices, drafts: in_state.call("DRAFT"), inactive: in_state.call("INACTIVE") }
  end

  # ---- the run

  def change_text(changes)
    changes.map { |field, old, new| "#{field}: #{show(old)} → #{show(new)}" }.join("; ")
  end

  def show(value)
    value.nil? ? "(none)" : value.inspect
  end

  # Prints one line per product (create, update, unchanged) and, with apply, writes. say gets
  # each line. Returns the number of products that differ from the file.
  def run(spec, api, apply:, activate:, say:)
    differ = 0
    differ += run_one_time(spec.fetch("one_time", []), api, apply: apply, activate: activate, say: say)
    differ += run_subscriptions(spec.fetch("subscriptions", []), api, apply: apply, activate: activate, say: say)
    say.call(apply ? "applied" : "nothing written (apply:true writes)")
    differ
  end

  def run_one_time(products, api, apply:, activate:, say:)
    current = api.list_one_time.to_h { |p| [p["productId"], p] }
    differ = products.count do |product|
      one_time_product(product, current[product["id"]], api, apply: apply, activate: activate, say: say)
    end
    (current.keys - products.map { |p| p["id"] }).sort.each do |id|
      say.call("kept      one-time #{id}: in the Console, not in the file")
    end
    differ
  end

  # Returns true when the product differs from the file. With activate, a new product's
  # purchase option and the drafts (never activated) are activated; an option a person
  # deactivated is left as it is.
  def one_time_product(product, current, api, apply:, activate:, say:)
    return create_one_time(product, api, apply: apply, activate: activate, say: say) if current.nil?

    id = product["id"]
    changes = one_time_changes(product, current)
    drafts = purchase_options_in(current, "DRAFT")
    to_activate = activate ? drafts : []
    notes = []
    notes << "inactive in the Console, left as is" unless purchase_options_in(current, "INACTIVE", "INACTIVE_PUBLISHED").empty?
    notes << "a draft (activate:true sells it)" unless drafts.empty? || activate
    note = notes.empty? ? "" : " (#{notes.join("; ")})"
    lines = []
    lines << change_text(changes) unless changes.empty?
    lines << "activate #{to_activate.join(", ")}" unless to_activate.empty?
    if lines.empty?
      say.call("unchanged one-time #{id}#{note}")
      return false
    end
    say.call("update    one-time #{id}: #{lines.join("; ")}#{note}")
    if changes.any? { |field, _, _| field == "price" }
      say.call("          the price is not changed by this lane: change it in the Play Console if it is meant")
    end
    return true unless apply

    version = current.dig("regionsVersion", "version") || api.convert(money(product["price"])).dig("regionVersion", "version")
    api.patch_one_time(id, one_time_patch(product, current), "listings", version) if changes.any? { |f, _, _| f != "price" }
    to_activate.each { |option| api.activate_purchase_option(id, option) }
    true
  end

  def create_one_time(product, api, apply:, activate:, say:)
    id = product["id"]
    state = activate ? "active" : "inactive (activate:true to sell it)"
    say.call("create    one-time #{id}: #{price_text(product["price"])}, #{product["listings"].size} languages, #{state}")
    return true unless apply

    converted = api.convert(money(product["price"]))
    api.create_one_time(one_time_body(product, api.package, converted), converted.dig("regionVersion", "version"))
    api.activate_purchase_option(id, PURCHASE_OPTION) if activate
    true
  end

  def run_subscriptions(subs, api, apply:, activate:, say:)
    current = api.list_subscriptions.to_h { |s| [s["productId"], s] }
    subs.count do |sub|
      conversions = sub["base_plans"].to_h { |plan| [plan["id"], api.convert(money(plan["price"]))] }
      version = conversions.values.first&.dig("regionVersion", "version")
      if current[sub["id"]].nil?
        create_subscription(sub, conversions, version, api, apply: apply, activate: activate, say: say)
        true
      else
        update_subscription(sub, current[sub["id"]], conversions, version, api, apply: apply, activate: activate, say: say)
      end
    end
  end

  def plan_list(sub)
    sub["base_plans"].map { |p| "#{p["id"]} #{p["period"]} #{price_text(p["price"])}" }.join(", ")
  end

  def create_subscription(sub, conversions, version, api, apply:, activate:, say:)
    state = activate ? "base plans activated" : "base plans stay drafts (activate:true to sell them)"
    say.call("create    subscription #{sub["id"]}: #{plan_list(sub)}; #{sub["listings"].size} languages; #{state}")
    return unless apply

    api.create_subscription(subscription_body(sub, api.package, conversions), version)
    sub["base_plans"].each { |plan| api.activate_base_plan(sub["id"], plan["id"]) } if activate
  end

  # Returns true when the subscription differs from the file. With activate, the base plans
  # this run adds and the drafts (never activated) are activated; a plan a person deactivated
  # (INACTIVE) is left as it is.
  def update_subscription(sub, current, conversions, version, api, apply:, activate:, say:)
    id = sub["id"]
    c = subscription_changes(sub, current)
    lines = []
    lines << change_text(c[:listings]) unless c[:listings].empty?
    lines << "new base plans #{c[:missing_plans].join(", ")}" unless c[:missing_plans].empty?
    c[:prices].each { |plan, old, new| lines << "#{plan} price: #{old} → #{new} (not applied: change it in the Play Console)" }
    to_activate = activate ? c[:drafts] + c[:missing_plans] : []
    lines << "activate #{to_activate.join(", ")}" unless to_activate.empty?
    notes = (c[:drafts] - to_activate).map { |plan| "#{plan} is a draft (activate:true sells it)" }
    notes += c[:inactive].map { |plan| "#{plan} is inactive in the Console, left as is" }
    if lines.empty?
      say.call("unchanged subscription #{id}#{notes.empty? ? "" : " (#{notes.join("; ")})"}")
      return false
    end
    say.call("update    subscription #{id}: #{(lines + notes).join("; ")}")
    return true unless apply

    patch_subscription(sub, current, conversions, version, c, api)
    to_activate.each { |plan| api.activate_base_plan(id, plan) }
    true
  end

  def patch_subscription(sub, current, conversions, version, changes, api)
    mask = []
    body = current.dup
    unless changes[:listings].empty?
      kept = (current["listings"] || []).reject { |l| sub["listings"].key?(l["languageCode"]) }
      body["listings"] = kept + subscription_listings(sub)
      mask << "listings"
    end
    unless changes[:missing_plans].empty?
      added = sub["base_plans"].select { |p| changes[:missing_plans].include?(p["id"]) }
      body["basePlans"] = (current["basePlans"] || []) + added.map { |p| base_plan_body(p, conversions.fetch(p["id"])) }
      mask << "basePlans"
    end
    api.patch_subscription(sub["id"], body, mask.join(","), version) unless mask.empty?
  end
end

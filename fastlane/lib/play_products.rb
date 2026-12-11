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
  DEFAULT_LOCALE = "en-US"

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

  def micros(amount)
    (BigDecimal(amount) * 1_000_000).to_i.to_s
  end

  def money(price)
    value = BigDecimal(price["amount"])
    units = value.fix.to_i
    { "currencyCode" => price["currency"], "units" => units.to_s, "nanos" => ((value - units) * 1_000_000_000).to_i }
  end

  # "EUR 4.99" from a file price, a Play Price ({currency, priceMicros}) or a Play Money.
  def price_text(price)
    return "none" if price.nil?
    return "#{price["currency"]} #{format("%.2f", BigDecimal(price["amount"]))}" if price.key?("amount")
    return "#{price["currency"]} #{format("%.2f", BigDecimal(price["priceMicros"].to_s) / 1_000_000)}" if price.key?("priceMicros")

    value = BigDecimal(price["units"].to_s) + (BigDecimal(price["nanos"].to_i) / 1_000_000_000)
    "#{price["currencyCode"]} #{format("%.2f", value)}"
  end

  def same_money?(a, b)
    return false if a.nil? || b.nil?

    a["currencyCode"] == b["currencyCode"] && a["units"].to_i == b["units"].to_i && a["nanos"].to_i == b["nanos"].to_i
  end

  # ---- one-time products (inappproducts)

  def one_time_body(product, package, active:)
    {
      "packageName" => package,
      "sku" => product["id"],
      "purchaseType" => "managedUser",
      "status" => active ? "active" : "inactive",
      "defaultLanguage" => DEFAULT_LOCALE,
      "defaultPrice" => { "currency" => product.dig("price", "currency"), "priceMicros" => micros(product.dig("price", "amount")) },
      "listings" => product["listings"].transform_values { |l| { "title" => l["name"], "description" => l["description"] } }
    }
  end

  # Changes the file asks for on an existing product: [field, old, new] triples. The status is
  # not one of them: an existing product inactive in the Console was made so by a person.
  def one_time_changes(product, current)
    changes = []
    wanted_price = { "currency" => product.dig("price", "currency"), "priceMicros" => micros(product.dig("price", "amount")) }
    current_price = current["defaultPrice"]
    unless current_price && current_price["currency"] == wanted_price["currency"] &&
           current_price["priceMicros"].to_s == wanted_price["priceMicros"]
      changes << ["price", price_text(current_price), price_text(wanted_price)]
    end
    product["listings"].each do |locale, listing|
      have = current.dig("listings", locale) || {}
      changes << ["name[#{locale}]", have["title"], listing["name"]] if have["title"] != listing["name"]
      changes << ["description[#{locale}]", have["description"], listing["description"]] if have["description"] != listing["description"]
    end
    changes
  end

  # The patch body: the Console's product with the file's listings merged in (locales only in
  # the Console stay). The price and the status are left as they are.
  def one_time_patch(product, current)
    listings = (current["listings"] || {}).merge(
      product["listings"].transform_values { |l| { "title" => l["name"], "description" => l["description"] } }
    )
    current.merge("listings" => listings)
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
    reference = money(plan["price"])
    other = converted["convertedOtherRegionsPrice"] || {}
    {
      "basePlanId" => plan["id"],
      "autoRenewingBasePlanType" => { "billingPeriodDuration" => plan["period"] },
      "regionalConfigs" => converted.fetch("convertedRegionPrices", {}).values.sort_by { |r| r["regionCode"] }.map do |r|
        { "regionCode" => r["regionCode"], "price" => r["price"], "newSubscriberAvailability" => true }
      end,
      "otherRegionsConfig" => {
        "eurPrice" => reference["currencyCode"] == "EUR" ? reference : other["eurPrice"],
        "usdPrice" => reference["currencyCode"] == "USD" ? reference : other["usdPrice"],
        "newSubscriberAvailability" => true
      }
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
    current = api.list_one_time.to_h { |p| [p["sku"], p] }
    differ = products.count do |product|
      one_time_product(product, current[product["id"]], api, apply: apply, activate: activate, say: say)
    end
    (current.keys - products.map { |p| p["id"] }).sort.each do |sku|
      say.call("kept      one-time #{sku}: in the Console, not in the file")
    end
    differ
  end

  # Returns true when the product differs from the file.
  def one_time_product(product, current, api, apply:, activate:, say:)
    id = product["id"]
    if current.nil?
      state = activate ? "active" : "inactive (activate:true to sell it)"
      say.call("create    one-time #{id}: #{price_text(product["price"])}, #{product["listings"].size} languages, #{state}")
      api.insert_one_time(one_time_body(product, api.package, active: activate)) if apply
      return true
    end
    changes = one_time_changes(product, current)
    note = current["status"] == "active" ? "" : " (inactive in the Console, left as is)"
    if changes.empty?
      say.call("unchanged one-time #{id}#{note}")
      return false
    end
    say.call("update    one-time #{id}: #{change_text(changes)}#{note}")
    if changes.any? { |field, _, _| field == "price" }
      say.call("          the price is not changed by this lane: change it in the Play Console if it is meant")
    end
    api.patch_one_time(id, one_time_patch(product, current)) if apply && changes.any? { |f, _, _| f != "price" }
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

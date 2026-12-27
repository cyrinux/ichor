# frozen_string_literal: true

# The logic of the `android products` lane (fastlane/Fastfile): fastlane/play-products.json
# against what the Play Console has. Pure functions on plain JSON hashes (the REST field names,
# camelCase) plus #run, which talks to an injected API object (PlayProductsApi in production,
# a fake in fastlane/test). Nothing here loads fastlane or the Google client.
#
# Prices: a file price is the consumer price, VAT included. Every region priced in the file's
# currency (the eurozone for EUR) pays exactly that; every other region gets Play's conversion
# of the pre-tax equivalent, file price / (1 + prices_include_tax). Play treats the input of
# convertRegionPrices as tax-exclusive, so converting the file price itself would add VAT on
# top (a 19.99 product sold 23.99 in France).
#
# Safety rules, kept here so the test covers them:
# - nothing is written without apply; a product is never deleted or deactivated;
# - a product or base plan is activated only with activate;
# - the prices of an existing product or base plan are printed in full and changed only with
#   reprice (a base plan's new price applies to new subscribers; Play keeps existing ones in
#   their legacy price cohort, and the lane never migrates them).
require "bigdecimal"
require "json"

module PlayProducts
  module_function

  # What a run may do, and where its lines go.
  Ctx = Struct.new(:api, :apply, :activate, :reprice, :rate, :say, keyword_init: true)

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

  # The reference VAT rate the file prices include ("prices_include_tax", 0.20 for 20 %); 0
  # when the file has none, so the file price is converted as it is.
  def tax_rate(spec)
    BigDecimal((spec["prices_include_tax"] || 0).to_s)
  end

  # The file price without the reference VAT, to the cent: what Play converts.
  def pre_tax(price, rate)
    amount = (BigDecimal(price["amount"]) / (1 + rate)).round(2, BigDecimal::ROUND_HALF_UP)
    { "currency" => price["currency"], "amount" => format("%.2f", amount) }
  end

  # Play's conversion (convertRegionPrices response) of a file price's pre-tax equivalent.
  def convert(ctx, price)
    ctx.api.convert(money(pre_tax(price, ctx.rate)))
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

  # Region code => Money, sorted by region: Play's conversion of the pre-tax price, except
  # the regions priced in the file's currency, which pay the file price exactly.
  def regional_prices(price, converted)
    reference = money(price)
    converted.fetch("convertedRegionPrices", {}).values.sort_by { |r| r["regionCode"] }.to_h do |r|
      [r["regionCode"], r.dig("price", "currencyCode") == reference["currencyCode"] ? reference : r["price"]]
    end
  end

  # The EUR and USD prices for regions Play has no price for (or may launch later): the file
  # price itself in its own currency, Play's conversion of the pre-tax price for the other one.
  def other_regions_prices(price, converted)
    reference = money(price)
    other = converted["convertedOtherRegionsPrice"] || {}
    {
      "eurPrice" => reference["currencyCode"] == "EUR" ? reference : other["eurPrice"],
      "usdPrice" => reference["currencyCode"] == "USD" ? reference : other["usdPrice"]
    }
  end

  # [region, old, new] for every region the Console prices whose price differs from the
  # computed one, then the new-regions prices (only when the Console has some). A region the
  # Console does not price is not added: its availability stays a person's choice.
  def region_changes(configs, have_other, wanted, wanted_other)
    regions = (configs || []).filter_map do |c|
      want = wanted[c["regionCode"]]
      [c["regionCode"], c["price"], want] if want && !same_money?(c["price"], want)
    end
    others = have_other.nil? ? [] : %w[eurPrice usdPrice].filter_map do |key|
      want = wanted_other[key]
      ["new regions #{key[0, 3].upcase}", have_other[key], want] if want && !same_money?(have_other[key], want)
    end
    regions.sort_by(&:first) + others
  end

  # "2 regions, new regions EUR differ".
  def region_summary(changes)
    others, regions = changes.partition { |region, _, _| region.start_with?("new regions") }
    parts = (regions.empty? ? [] : ["#{regions.size} regions"]) + others.map(&:first)
    "regional prices: #{parts.join(", ")} differ"
  end

  def repriced_configs(configs, wanted)
    (configs || []).map { |c| wanted[c["regionCode"]] ? c.merge("price" => wanted[c["regionCode"]]) : c }
  end

  # The new-regions config with the computed prices (availability kept), or nil when it had none.
  def repriced_other(have_other, wanted_other)
    have_other&.merge(wanted_other.compact)
  end

  # ---- one-time products (monetization.onetimeproducts)
  #
  # A product holds its listings and its purchase options; the lane makes one buy option
  # (PURCHASE_OPTION), legacy compatible so every Billing Library flow can buy it. Its price
  # is per region (#regional_prices), and newRegionsConfig holds the file price itself: that
  # is the reference a later run compares against, as for a base plan.
  PURCHASE_OPTION = "buy"

  def one_time_listings(product)
    product["listings"].map { |locale, l| { "languageCode" => locale, "title" => l["name"], "description" => l["description"] } }
  end

  # A new product, priced from Play's conversion of the pre-tax price (convertRegionPrices
  # response). Purchase options start as drafts; activate is a separate call.
  def one_time_body(product, package, converted)
    {
      "packageName" => package,
      "productId" => product["id"],
      "listings" => one_time_listings(product),
      "purchaseOptions" => [{
        "purchaseOptionId" => PURCHASE_OPTION,
        "buyOption" => { "legacyCompatible" => true, "multiQuantityEnabled" => false },
        "regionalPricingAndAvailabilityConfigs" => regional_prices(product["price"], converted).map do |region, price|
          { "regionCode" => region, "price" => price, "availability" => "AVAILABLE" }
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

  # The regional price changes of an existing product's main purchase option.
  def one_time_region_changes(product, current, converted)
    option = main_purchase_option(current) || {}
    region_changes(option["regionalPricingAndAvailabilityConfigs"], option["newRegionsConfig"],
                   regional_prices(product["price"], converted), other_regions_prices(product["price"], converted))
  end

  # The patch body: the Console's product with the file's listings merged in (locales only in
  # the Console stay). Sent with the update mask "listings", so prices and states stay.
  def one_time_patch(product, current)
    kept = (current["listings"] || []).reject { |l| product["listings"].key?(l["languageCode"]) }
    current.merge("listings" => kept + one_time_listings(product))
  end

  # The product with its main purchase option repriced; sent with the update mask
  # "purchaseOptions". Availability, state and the other options stay as they are.
  def one_time_reprice(product, current, converted)
    main = main_purchase_option(current)
    wanted = regional_prices(product["price"], converted)
    other = other_regions_prices(product["price"], converted)
    options = current["purchaseOptions"].map do |o|
      next o unless o.equal?(main)

      repriced = o.merge("regionalPricingAndAvailabilityConfigs" => repriced_configs(o["regionalPricingAndAvailabilityConfigs"], wanted))
      o["newRegionsConfig"] ? repriced.merge("newRegionsConfig" => repriced_other(o["newRegionsConfig"], other)) : repriced
    end
    current.merge("purchaseOptions" => options)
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

  # A new base plan, priced like a one-time product (#regional_prices). The reference price
  # for other regions is the file price itself, so a later run compares against exactly what
  # the file says.
  def base_plan_body(plan, converted)
    {
      "basePlanId" => plan["id"],
      "autoRenewingBasePlanType" => { "billingPeriodDuration" => plan["period"] },
      "regionalConfigs" => regional_prices(plan["price"], converted).map do |region, price|
        { "regionCode" => region, "price" => price, "newSubscriberAvailability" => true }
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

  # The regional price changes of an existing base plan.
  def base_plan_region_changes(plan, have, converted)
    region_changes(have["regionalConfigs"], have["otherRegionsConfig"],
                   regional_prices(plan["price"], converted), other_regions_prices(plan["price"], converted))
  end

  # An existing base plan with the computed prices; availability and state stay.
  def base_plan_reprice(plan, have, converted)
    repriced = have.merge("regionalConfigs" => repriced_configs(have["regionalConfigs"], regional_prices(plan["price"], converted)))
    other = repriced_other(have["otherRegionsConfig"], other_regions_prices(plan["price"], converted))
    other ? repriced.merge("otherRegionsConfig" => other) : repriced
  end

  # What differs on an existing subscription.
  # { listings: [[field, old, new]], missing_plans: [ids], prices: [[plan, old, new]],
  #   regions: { plan => [[region, old, new]] } (plans with a difference only),
  #   drafts: [ids never activated], inactive: [ids a person deactivated] }
  def subscription_changes(sub, current, conversions)
    plans = (current["basePlans"] || []).to_h { |b| [b["basePlanId"], b] }
    existing = sub["base_plans"].select { |p| plans.key?(p["id"]) }
    prices = existing.filter_map do |plan|
      old = reference_price(plans[plan["id"]], plan.dig("price", "currency"))
      [plan["id"], old ? price_text(old) : "none", price_text(plan["price"])] unless same_money?(old, money(plan["price"]))
    end
    regions = existing.to_h { |plan| [plan["id"], base_plan_region_changes(plan, plans[plan["id"]], conversions.fetch(plan["id"]))] }
    in_state = ->(state) { sub["base_plans"].map { |p| p["id"] }.select { |id| plans.dig(id, "state") == state } }
    {
      listings: subscription_listing_changes(sub, current), missing_plans: sub["base_plans"].map { |p| p["id"] } - plans.keys,
      prices: prices, regions: regions.reject { |_, changes| changes.empty? },
      drafts: in_state.call("DRAFT"), inactive: in_state.call("INACTIVE")
    }
  end

  def subscription_listing_changes(sub, current)
    have_listings = (current["listings"] || []).to_h { |l| [l["languageCode"], l] }
    subscription_listings(sub).flat_map do |want|
      have = have_listings[want["languageCode"]] || {}
      %w[title description benefits].filter_map do |field|
        old = field == "benefits" ? (have["benefits"] || []) : have[field]
        ["#{field}[#{want["languageCode"]}]", have[field], want[field]] if old != want[field]
      end
    end
  end

  # ---- the run

  def change_text(changes)
    changes.map { |field, old, new| "#{field}: #{show(old)} → #{show(new)}" }.join("; ")
  end

  def show(value)
    value.nil? ? "(none)" : value.inspect
  end

  # One line per region: "          pro FR: EUR 23.99 → EUR 19.99".
  def say_regions(ctx, label, changes)
    changes.each { |region, old, new| ctx.say.call("          #{label} #{region}: #{price_text(old)} → #{price_text(new)}") }
  end

  # Prints one line per product (create, update, unchanged) and, with apply, writes. say gets
  # each line; with reprice, also one line per region whose price changes. Returns the number
  # of products that differ from the file.
  def run(spec, api, apply:, activate:, say:, reprice: false)
    ctx = Ctx.new(api: api, apply: apply, activate: activate, reprice: reprice, rate: tax_rate(spec), say: say)
    differ = run_one_time(spec.fetch("one_time", []), ctx)
    differ += run_subscriptions(spec.fetch("subscriptions", []), ctx)
    say.call(apply ? "applied" : "nothing written (apply:true writes)")
    differ
  end

  def run_one_time(products, ctx)
    current = ctx.api.list_one_time.to_h { |p| [p["productId"], p] }
    differ = products.count { |product| one_time_product(product, current[product["id"]], ctx) }
    (current.keys - products.map { |p| p["id"] }).sort.each do |id|
      ctx.say.call("kept      one-time #{id}: in the Console, not in the file")
    end
    differ
  end

  # Returns true when the product differs from the file. With activate, a new product's
  # purchase option and the drafts (never activated) are activated; an option a person
  # deactivated is left as it is. With reprice, its regional prices are updated.
  def one_time_product(product, current, ctx)
    return create_one_time(product, ctx) if current.nil?

    id = product["id"]
    converted = convert(ctx, product["price"])
    changes = one_time_changes(product, current)
    regions = one_time_region_changes(product, current, converted)
    drafts = purchase_options_in(current, "DRAFT")
    to_activate = ctx.activate ? drafts : []
    notes = []
    notes << "inactive in the Console, left as is" unless purchase_options_in(current, "INACTIVE", "INACTIVE_PUBLISHED").empty?
    notes << "a draft (activate:true sells it)" unless drafts.empty? || ctx.activate
    note = notes.empty? ? "" : " (#{notes.join("; ")})"
    lines = []
    lines << change_text(changes) unless changes.empty?
    lines << region_summary(regions) + (ctx.reprice ? "" : " (reprice:true changes them)") unless regions.empty?
    lines << "activate #{to_activate.join(", ")}" unless to_activate.empty?
    if lines.empty?
      ctx.say.call("unchanged one-time #{id}#{note}")
      return false
    end
    ctx.say.call("update    one-time #{id}: #{lines.join("; ")}#{note}")
    say_regions(ctx, id, regions) if ctx.reprice
    ctx.say.call("          the prices are not changed without reprice:true") unless regions.empty? || ctx.reprice
    return true unless ctx.apply

    patch_one_time(product, current, converted, changes, regions, ctx)
    to_activate.each { |option| ctx.api.activate_purchase_option(id, option) }
    true
  end

  def patch_one_time(product, current, converted, changes, regions, ctx)
    mask = []
    body = current
    if changes.any? { |field, _, _| field != "price" }
      body = one_time_patch(product, body)
      mask << "listings"
    end
    if ctx.reprice && !regions.empty?
      body = one_time_reprice(product, body, converted)
      mask << "purchaseOptions"
    end
    return if mask.empty?

    current_version = current.dig("regionsVersion", "version")
    version = mask.include?("purchaseOptions") || current_version.nil? ? converted.dig("regionVersion", "version") : current_version
    ctx.api.patch_one_time(product["id"], body, mask.join(","), version)
  end

  def create_one_time(product, ctx)
    id = product["id"]
    state = ctx.activate ? "active" : "inactive (activate:true to sell it)"
    ctx.say.call("create    one-time #{id}: #{price_text(product["price"])}, #{product["listings"].size} languages, #{state}")
    return true unless ctx.apply

    converted = convert(ctx, product["price"])
    ctx.api.create_one_time(one_time_body(product, ctx.api.package, converted), converted.dig("regionVersion", "version"))
    ctx.api.activate_purchase_option(id, PURCHASE_OPTION) if ctx.activate
    true
  end

  def run_subscriptions(subs, ctx)
    current = ctx.api.list_subscriptions.to_h { |s| [s["productId"], s] }
    subs.count do |sub|
      conversions = sub["base_plans"].to_h { |plan| [plan["id"], convert(ctx, plan["price"])] }
      version = conversions.values.first&.dig("regionVersion", "version")
      if current[sub["id"]].nil?
        create_subscription(sub, conversions, version, ctx)
        true
      else
        update_subscription(sub, current[sub["id"]], conversions, version, ctx)
      end
    end
  end

  def plan_list(sub)
    sub["base_plans"].map { |p| "#{p["id"]} #{p["period"]} #{price_text(p["price"])}" }.join(", ")
  end

  def create_subscription(sub, conversions, version, ctx)
    state = ctx.activate ? "base plans activated" : "base plans stay drafts (activate:true to sell them)"
    ctx.say.call("create    subscription #{sub["id"]}: #{plan_list(sub)}; #{sub["listings"].size} languages; #{state}")
    return unless ctx.apply

    ctx.api.create_subscription(subscription_body(sub, ctx.api.package, conversions), version)
    sub["base_plans"].each { |plan| ctx.api.activate_base_plan(sub["id"], plan["id"]) } if ctx.activate
  end

  # Returns true when the subscription differs from the file. With activate, the base plans
  # this run adds and the drafts (never activated) are activated; a plan a person deactivated
  # (INACTIVE) is left as it is. With reprice, the base plans' regional prices are updated for
  # new subscribers; existing subscribers keep theirs (Play's legacy price cohort).
  def update_subscription(sub, current, conversions, version, ctx)
    id = sub["id"]
    c = subscription_changes(sub, current, conversions)
    lines = subscription_lines(c, ctx)
    to_activate = ctx.activate ? c[:drafts] + c[:missing_plans] : []
    lines << "activate #{to_activate.join(", ")}" unless to_activate.empty?
    notes = (c[:drafts] - to_activate).map { |plan| "#{plan} is a draft (activate:true sells it)" }
    notes += c[:inactive].map { |plan| "#{plan} is inactive in the Console, left as is" }
    if lines.empty?
      ctx.say.call("unchanged subscription #{id}#{notes.empty? ? "" : " (#{notes.join("; ")})"}")
      return false
    end
    ctx.say.call("update    subscription #{id}: #{(lines + notes).join("; ")}")
    c[:regions].each { |plan, changes| say_regions(ctx, "#{id}/#{plan}", changes) } if ctx.reprice
    return true unless ctx.apply

    patch_subscription(sub, current, conversions, version, c, ctx)
    to_activate.each { |plan| ctx.api.activate_base_plan(id, plan) }
    true
  end

  def subscription_lines(changes, ctx)
    lines = []
    lines << change_text(changes[:listings]) unless changes[:listings].empty?
    lines << "new base plans #{changes[:missing_plans].join(", ")}" unless changes[:missing_plans].empty?
    reprice_note = ctx.reprice ? "new subscribers only; existing ones keep theirs" : "reprice:true applies it to new subscribers"
    changes[:prices].each { |plan, old, new| lines << "#{plan} price: #{old} → #{new} (#{reprice_note})" }
    changes[:regions].each do |plan, regions|
      lines << "#{plan} #{region_summary(regions)}#{ctx.reprice ? "" : " (reprice:true changes them)"}"
    end
    lines
  end

  def patch_subscription(sub, current, conversions, version, changes, ctx)
    mask = []
    body = current.dup
    unless changes[:listings].empty?
      kept = (current["listings"] || []).reject { |l| sub["listings"].key?(l["languageCode"]) }
      body["listings"] = kept + subscription_listings(sub)
      mask << "listings"
    end
    plans = repriced_base_plans(sub, current, conversions, changes, ctx)
    added = sub["base_plans"].select { |p| changes[:missing_plans].include?(p["id"]) }
    if plans != (current["basePlans"] || []) || !added.empty?
      body["basePlans"] = plans + added.map { |p| base_plan_body(p, conversions.fetch(p["id"])) }
      mask << "basePlans"
    end
    ctx.api.patch_subscription(sub["id"], body, mask.join(","), version) unless mask.empty?
  end

  # The Console's base plans, those with region changes repriced when reprice is set.
  def repriced_base_plans(sub, current, conversions, changes, ctx)
    plans = current["basePlans"] || []
    return plans unless ctx.reprice

    wanted = sub["base_plans"].to_h { |p| [p["id"], p] }
    plans.map do |have|
      id = have["basePlanId"]
      changes[:regions].key?(id) ? base_plan_reprice(wanted[id], have, conversions.fetch(id)) : have
    end
  end
end

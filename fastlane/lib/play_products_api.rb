# frozen_string_literal: true

# The Google Play Developer API calls of the `android products` lane, on plain JSON hashes
# (REST field names) in and out, so fastlane/lib/play_products.rb never sees a client object.
# `service` is the AndroidPublisherService fastlane's Supply client builds from SUPPLY_JSON_KEY
# (service account, external_account from Workload Identity Federation, or ADC).
#
# Methods, as google-apis-androidpublisher_v3 names them (fastlane needs ~> 0.99):
#   inappproducts:            list_inappproducts, insert_inappproduct, patch_inappproduct
#   monetization.subscriptions: list_monetization_subscriptions, create_monetization_subscription,
#                             patch_monetization_subscription, activate_base_plan
#   pricing:convertRegionPrices: convert_monetization_region_prices (computes, writes nothing)
require "json"

class PlayProductsApi
  attr_reader :package

  def initialize(service, package)
    @service = service
    @package = package
    @types = Google::Apis::AndroidpublisherV3
  end

  # One-time products only: this legacy list also returns legacy subscriptions.
  def list_one_time
    products = []
    token = nil
    loop do
      page = @service.list_inappproducts(@package, token: token)
      products.concat((page.inappproduct || []).map { |p| plain(p) })
      token = page.token_pagination&.next_page_token
      break if token.nil? || token.empty?
    end
    products.select { |p| p["purchaseType"] == "managedUser" }
  end

  def list_subscriptions
    subs = []
    token = nil
    loop do
      page = @service.list_monetization_subscriptions(@package, page_token: token)
      subs.concat((page.subscriptions || []).map { |s| plain(s) })
      token = page.next_page_token
      break if token.nil? || token.empty?
    end
    subs
  end

  def convert(money)
    request = @types::ConvertRegionPricesRequest.from_json(JSON.generate("price" => money))
    plain(@service.convert_monetization_region_prices(@package, request))
  end

  # Missing region prices are converted from the default price (Play's own conversion).
  def insert_one_time(body)
    @service.insert_inappproduct(@package, @types::InAppProduct.from_json(JSON.generate(body)), auto_convert_missing_prices: true)
  end

  def patch_one_time(sku, body)
    @service.patch_inappproduct(@package, sku, @types::InAppProduct.from_json(JSON.generate(body)))
  end

  def create_subscription(body, regions_version)
    @service.create_monetization_subscription(
      @package, @types::Subscription.from_json(JSON.generate(body)),
      product_id: body["productId"], regions_version_version: regions_version
    )
  end

  def patch_subscription(product_id, body, update_mask, regions_version)
    @service.patch_monetization_subscription(
      @package, product_id, @types::Subscription.from_json(JSON.generate(body)),
      update_mask: update_mask, regions_version_version: regions_version
    )
  end

  def activate_base_plan(product_id, base_plan_id)
    request = @types::ActivateBasePlanRequest.new(package_name: @package, product_id: product_id, base_plan_id: base_plan_id)
    @service.activate_base_plan(@package, product_id, base_plan_id, request)
  end

  private

  def plain(object)
    JSON.parse(object.to_json)
  end
end

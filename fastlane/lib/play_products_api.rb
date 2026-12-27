# frozen_string_literal: true

# The Google Play Developer API calls of the `android products` lane, on plain JSON hashes
# (REST field names) in and out, so fastlane/lib/play_products.rb never sees a client object.
# `service` is the AndroidPublisherService fastlane's Supply client builds from SUPPLY_JSON_KEY
# (service account, external_account from Workload Identity Federation, or ADC).
#
# Methods, as google-apis-androidpublisher_v3 names them (fastlane needs ~> 0.99; checked
# against 0.113.0, the version fastlane 2.243 installs):
#   monetization.onetimeproducts: list_monetization_onetimeproducts,
#                             patch_monetization_onetimeproduct (allow_missing creates),
#                             batch_monetization_onetimeproduct_purchase_option_update_states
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

  # The legacy inappproducts API is not used: Play refuses its list call now.
  def list_one_time
    products = []
    token = nil
    loop do
      page = @service.list_monetization_onetimeproducts(@package, page_token: token)
      products.concat((page.one_time_products || []).map { |p| plain(p) })
      token = page.next_page_token
      break if token.nil? || token.empty?
    end
    products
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

  # A patch with allow_missing creates the product (the update mask is ignored then).
  def create_one_time(body, regions_version)
    @service.patch_monetization_onetimeproduct(
      @package, body["productId"], @types::OneTimeProduct.from_json(JSON.generate(body)),
      allow_missing: true, update_mask: "listings,purchaseOptions", regions_version_version: regions_version
    )
  end

  def patch_one_time(product_id, body, update_mask, regions_version)
    @service.patch_monetization_onetimeproduct(
      @package, product_id, @types::OneTimeProduct.from_json(JSON.generate(body)),
      update_mask: update_mask, regions_version_version: regions_version
    )
  end

  def activate_purchase_option(product_id, purchase_option_id)
    activate = @types::ActivatePurchaseOptionRequest.new(package_name: @package, product_id: product_id, purchase_option_id: purchase_option_id)
    request = @types::BatchUpdatePurchaseOptionStatesRequest.new(
      requests: [@types::UpdatePurchaseOptionStateRequest.new(activate_purchase_option_request: activate)]
    )
    @service.batch_monetization_onetimeproduct_purchase_option_update_states(@package, product_id, request)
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

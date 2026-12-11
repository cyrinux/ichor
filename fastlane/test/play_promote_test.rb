# frozen_string_literal: true

# Run: ruby -Ifastlane/lib fastlane/test/play_promote_test.rb (just play-lanes-test)
require "minitest/autorun"
require "play_promote"

class PlayPromoteTest < Minitest::Test
  SKIPS = {
    skip_upload_apk: true, skip_upload_aab: true, skip_upload_metadata: true,
    skip_upload_images: true, skip_upload_screenshots: true
  }.freeze

  # The options play-production.yml passed to `fastlane supply` before the lane, one by one.
  def test_a_new_release_is_promoted_from_internal_as_the_workflow_did
    expected = {
      version_code: 1234, metadata_path: "fastlane/metadata/android",
      track: "internal", track_promote_to: "production",
      track_promote_release_status: "completed", rollout: "0.2"
    }.merge(SKIPS)
    assert_equal expected, PlayPromote.options(version_code: 1234, rollout: "0.2", in_production: false)
  end

  def test_a_release_already_in_production_only_changes_its_rollout
    expected = {
      version_code: 1234, metadata_path: "fastlane/metadata/android",
      track: "production", rollout: "1"
    }.merge(SKIPS)
    assert_equal expected, PlayPromote.options(version_code: 1234, rollout: "1", in_production: true)
  end

  def test_version_code_is_a_positive_whole_number
    assert_equal 1234, PlayPromote.version_code("1234")
    assert_equal 1234, PlayPromote.version_code(1234)
    ["", nil, "0", "-3", "12a", "1.5", "0123"].each do |bad|
      assert_raises(ArgumentError, bad.inspect) { PlayPromote.version_code(bad) }
    end
  end

  def test_rollout_is_a_share_of_users_everyone_by_default
    assert_equal "1", PlayPromote.rollout(nil)
    assert_equal "1", PlayPromote.rollout("")
    assert_equal "0.2", PlayPromote.rollout("0.2")
    assert_equal "1.0", PlayPromote.rollout("1.0")
    ["0", "-0.1", "1.5", "abc"].each do |bad|
      assert_raises(ArgumentError, bad) { PlayPromote.rollout(bad) }
    end
  end

  # google_play_track_version_codes returns integers: compared as integers, not text.
  def test_in_production_compares_version_codes_as_integers
    assert PlayPromote.in_production?([1233, 1234], 1234)
    assert PlayPromote.in_production?(["1234"], 1234)
    refute PlayPromote.in_production?([12_345], 1234)
    refute PlayPromote.in_production?([], 1234)
    refute PlayPromote.in_production?(nil, 1234)
  end
end

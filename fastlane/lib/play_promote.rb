# frozen_string_literal: true

# The `android promote` lane's options for upload_to_play_store, option for option what
# play-production.yml sent to `fastlane supply`: nothing uploaded, only the release notes of
# fastlane/metadata/android written. Pure (no fastlane): fastlane/test/play_promote_test.rb.
module PlayPromote
  METADATA_PATH = "fastlane/metadata/android"

  # Without a bundle, supply promotes or re-rolls the release Play already has for the code.
  SKIPS = {
    skip_upload_apk: true,
    skip_upload_aab: true,
    skip_upload_metadata: true,
    skip_upload_images: true,
    skip_upload_screenshots: true
  }.freeze

  # A positive whole number ("123" from the command line): what Play keys a release on.
  def self.version_code(value)
    text = value.to_s.strip
    raise ArgumentError, "version_code:<versionCode> is required, a positive whole number, got '#{value}'" unless text.match?(/\A[1-9][0-9]*\z/)

    Integer(text, 10)
  end

  # The share of users, in (0, 1]; "1" (everyone, completes a staged rollout) when not given.
  # Kept as the text given: supply's rollout option is a string.
  def self.rollout(value)
    text = value.to_s.strip
    text = "1" if text.empty?
    share = Float(text, exception: false)
    raise ArgumentError, "rollout must be in (0, 1], got '#{value}'" if share.nil? || share <= 0 || share > 1

    text
  end

  # [in_production]: the production track already lists [version_code] (a staged rollout to
  # raise or finish); else the internal release is promoted to production, completed.
  def self.options(version_code:, rollout:, in_production:)
    common = { version_code: version_code, metadata_path: METADATA_PATH }.merge(SKIPS)
    if in_production
      common.merge(track: "production", rollout: rollout)
    else
      common.merge(
        track: "internal",
        track_promote_to: "production",
        track_promote_release_status: "completed",
        rollout: rollout
      )
    end
  end

  # Whether [codes] (google_play_track_version_codes: integers) hold [version_code].
  def self.in_production?(codes, version_code)
    Array(codes).map { |c| Integer(c.to_s, 10, exception: false) }.include?(version_code)
  end
end

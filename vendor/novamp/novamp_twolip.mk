#
# Novamp OS product for Xiaomi Redmi Note 6 Pro (twolip / tulip).
#
# Bootstrap strategy:
#   Inherit the audited LineageOS device product unchanged so its device,
#   vendor, overlay, and hardware package dependencies remain intact.
#   Override only the product identity here. Package minimisation is a later,
#   measured phase after a successful baseline build and device validation.
#

$(call inherit-product, device/xiaomi/twolip/lineage_twolip.mk)

# Novamp product identity.
PRODUCT_NAME := novamp_twolip
PRODUCT_DEVICE := twolip
PRODUCT_BRAND := Xiaomi
PRODUCT_MANUFACTURER := Xiaomi
PRODUCT_MODEL := Redmi Note 6 Pro

# Do not carry the upstream Lineage GMS client identifier into Novamp.
PRODUCT_GMS_CLIENTID_BASE :=

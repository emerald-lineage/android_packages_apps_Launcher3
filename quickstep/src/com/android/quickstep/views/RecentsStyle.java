/*
 * Copyright (C) 2024-2026 crDroid Android Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.quickstep.views;

/**
 * Computes the visual transform (scale / translation / elevation / dim) of a single task card
 * for the custom recents layout styles (Kami, iOS, OxygenOS and the HyperOS stack).
 */
final class RecentsStyle {
    /** Fraction of the card size the card travels before a stacked card starts to be pulled. */
    private static final float DEAD_ZONE_KAMI = 0.6f;
    private static final float DEAD_ZONE_IOS = 0.1f;

    // HyperOS (MiuiHome TaskStackViewsAlgorithmStack) deck geometry, as fractions of the window.
    /** Width of the focused card. */
    private static final float HOS_CARD_WIDTH = 0.675f;
    /** Focused card's older-side edge, measured from the older-side screen edge. */
    private static final float HOS_CARD_EDGE = 0.22f;
    /** One page newer: its older-side edge, on top of the focused card. */
    private static final float HOS_NEWER_EDGE = 0.66f;
    /** Two pages newer: its older-side edge, just off the screen. */
    private static final float HOS_OFF_EDGE = 1f;
    /** Older-side edges and scales of the cards peeking out behind the focused one. */
    private static final float[] HOS_OLDER_EDGES = {0.05f, 0f};
    private static final float[] HOS_OLDER_SCALES = {0.975f, 0.95f};
    /** Cards peeking out behind the focused one; deeper cards hide behind the last. */
    private static final int HOS_DECK_DEPTH = 2;
    /** Deepest dim applied to a card at the back of the deck. */
    private static final float HOS_MAX_DIM = 0.23f;
    /** Exponent of the dim curve over the deck depth. */
    private static final float HOS_DIM_EXPONENT = 2.5f;
    /** TranslationZ step per page of depth; keeps newer cards above and older cards below. */
    private static final float HOS_ELEVATION_STEP = 10f;
    /**
     * Swipe response curve: depth is warped by this amplitude (in pages) before the deck layout
     * is applied. Cards therefore cover most of the way quickly around page boundaries (where a
     * swipe starts and snaps) and ease in the middle; integer depths are unchanged, so all rest
     * positions stay exactly the MiuiHome ones. 0 = linear, 0.07 gives ~1.44x speed at the
     * boundaries and ~0.56x mid-swipe.
     */
    private static final float HOS_SWIPE_TWIST = 0.07f;

    float scale = 1f;
    /** Translation along the paging axis (X for the regular horizontal recents). */
    float translation;
    /** Translation across the paging axis (Y for the regular horizontal recents). */
    float secondaryTranslation;
    float elevation;
    float dim;

    /**
     * Horizontal pull of a stacked card at the given distance from the centre, as a magnitude
     * (a view translation, i.e. towards the centre). The only place the stack math lives, so the
     * layout can never drift from what the dismiss reflow expects.
     */
    private static float stackShift(String style, float absDist, float taskSize) {
        if (taskSize <= 0f || absDist <= 0f) {
            return 0f;
        }
        if ("staple".equals(style)) {
            // Kami: the card stays in place for most of the swipe, so the pile is wide and the
            // neighbours stay clearly visible - that is what tells it apart from iOS.
            float excess = excessBeyond(absDist, taskSize, DEAD_ZONE_KAMI);
            float squish = Math.min(excess, (float) (Math.log10(1f + excess) * 12f));
            return excess - squish;
        }
        if ("ios".equals(style)) {
            float excess = excessBeyond(absDist, taskSize, DEAD_ZONE_IOS);
            float squish = Math.min(excess, (float) (Math.log10(1f + excess) * 45f));
            return excess - squish;
        }
        if ("oxygen".equals(style)) {
            float bend = taskSize * 0.02f;
            float visualDistance = 2f * absDist
                    / ((float) Math.sqrt(1f + absDist / bend) + 1f);
            return absDist - visualDistance;
        }
        return 0f;
    }

    /** Distance beyond the dead zone where a stacked card starts to be pulled. */
    private static float excessBeyond(float absDist, float taskSize, float deadZone) {
        return Math.max(0f, absDist - taskSize * deadZone);
    }

    /** Whether the given style pulls the card on the side it is given (see {@link #stackShift}). */
    private static boolean pullsSide(String style, float dist) {
        if ("staple".equals(style) || "ios".equals(style) || "oxygen".equals(style)) {
            // Only the incoming page is pulled: pulling the outgoing one as well makes the two
            // cards ride over each other while paging and while dismissing a card.
            return dist < 0f;
        }
        return false;
    }

    /**
     * @param distance              offset of the card's page from the focused page along the
     *                              paging axis, including any pending dismiss/reflow travel
     * @param taskSize              size of the task card along the paging axis
     * @param pageSpacing           gap between two neighbouring pages
     * @param progress              0 = natural paged layout, 1 = fully settled style
     * @param recentsRtl            whether the paged layout runs right-to-left
     * @param windowPrimary         window size along the paging axis
     * @param naturalPrimaryCenter centre of the focused card along the paging axis
     */
    void update(String style, float distance, float taskSize, float pageSpacing,
            float progress, boolean recentsRtl, float windowPrimary,
            float naturalPrimaryCenter) {
        scale = 1f;
        translation = 0f;
        secondaryTranslation = 0f;
        elevation = 0f;
        dim = 0f;
        if (taskSize <= 0f || progress <= 0f || "default".equals(style)) {
            return;
        }
        progress = Math.min(1f, progress);
        if ("hyperos".equals(style)) {
            updateHyperOs(distance, taskSize, pageSpacing, progress, recentsRtl,
                    windowPrimary, naturalPrimaryCenter);
            return;
        }
        float dist = recentsRtl ? distance : -distance;
        float absDist = Math.abs(dist);
        float scaleProgress = Math.min(1f, absDist / Math.max(1f, taskSize + pageSpacing));
        if ("stock".equals(style)) {
            scale = 1f - 0.15f * scaleProgress * progress;
            return;
        }
        float minScale = "oxygen".equals(style) ? 0.92f : 0.85f;
        float targetScale = 1f - (1f - minScale) * scaleProgress;
        float shift = 0f;

        if (!pullsSide(style, dist)) {
            scale = 1f + (targetScale - 1f) * progress;
            return;
        }

        shift = stackShift(style, absDist, taskSize);
        if ("staple".equals(style)) {
            // Kami reads by geometry, not by shading: no dim, a mild elevation and a card that
            // keeps its size longer than the iOS one.
            float excess = excessBeyond(absDist, taskSize, DEAD_ZONE_KAMI);
            elevation = -(excess / taskSize) * 20f;
            targetScale *= Math.max(0.75f, 1f - excess / (taskSize * 2.5f) * 0.15f);
        } else if ("ios".equals(style)) {
            float excess = excessBeyond(absDist, taskSize, DEAD_ZONE_IOS);
            elevation = -(excess / taskSize) * 24f;
            float depth = Math.min(1f, excess / (taskSize * 1.5f));
            dim = 0.3f * depth;
            targetScale *= 1f - depth * 0.15f;
        } else if ("oxygen".equals(style)) {
            elevation = -(absDist / taskSize) * 12f;
            targetScale *= Math.max(0.85f, 1f - absDist / (taskSize * 3f) * 0.1f);
        }

        translation = -Math.signum(dist) * shift;
        scale = 1f + (targetScale - 1f) * progress;
        translation *= (recentsRtl ? 1f : -1f) * progress;
        elevation *= progress;
        dim *= progress;
    }

    /**
     * HyperOS 3 "stacked" recents layout (MiuiHome's TaskStackViewsAlgorithmStack).
     *
     * <p>The focused card is 67.5% of the window width, its older-side edge 22% in from the
     * older screen edge. The cards peeking out behind it have their older-side edges at 5% and
     * 0% of the window and are scaled to 97.5% and 95%. The next newer card lies on top of the
     * focused one and starts at 66% of the window, the second newer one waits just off screen.
     * Cards move linearly between those rest places as the pages scroll, so the deck follows the
     * finger and the dismiss reflow; newer cards draw above the focused card and older cards
     * below it, the deeper the lower.
     *
     * <p>Vertically the deck is not moved: every card keeps the centre the task card already has
     * in the other styles, so the focused card stays exactly where it is in Kami / iOS / OxygenOS
     * and the action row under the card ("Screenshot / Clear all") never has to move. MiuiHome
     * itself drops the deck lower (its top at 18.2% of the window), which only makes sense when
     * the bottom area is laid out for it.
     */
    private void updateHyperOs(float distance, float taskSize, float pageSpacing, float progress,
            boolean recentsRtl, float windowPrimary, float naturalPrimaryCenter) {
        if (windowPrimary <= 0f) {
            return;
        }
        float pageSize = taskSize + pageSpacing;
        if (pageSize <= 0f) {
            return;
        }
        // Positive depth = older than the focused card. AOSP's paged layout puts older pages on
        // the left in LTR (newer on the right) and mirrors it in RTL, so distance is negative for
        // older pages in LTR and positive in RTL. The HyperOS deck keeps that direction: older
        // cards tuck behind on the left, newer ones overlap from the right.
        boolean olderToLeft = !recentsRtl;
        float rawDepth = (olderToLeft ? -distance : distance) / pageSize;
        // Deck depth follows the swipe a bit faster around the page boundaries (see HOS_SWIPE_TWIST);
        // the natural page position below still uses the untouched raw depth.
        float depth = hyperOsTwist(rawDepth);

        float focusEdge = HOS_CARD_EDGE;
        float edge = hyperOsEdge(depth, focusEdge);
        float relativeScale = hyperOsScale(depth);
        float focusCardSize = HOS_CARD_WIDTH * windowPrimary;
        float cardSize = relativeScale * focusCardSize;

        float targetCenterPrimary;
        if (olderToLeft) {
            targetCenterPrimary = edge * windowPrimary + cardSize / 2f;
        } else {
            targetCenterPrimary = windowPrimary - edge * windowPrimary - cardSize / 2f;
        }
        // Natural place of the card in the paged layout at this raw depth (0 = focused).
        float naturalCenter = naturalPrimaryCenter
                + (olderToLeft ? -1f : 1f) * rawDepth * pageSize;
        float primaryShift = targetCenterPrimary - naturalCenter;

        // Vertically the deck stays where the task card already is in the other styles (the
        // natural task rect centre): only the horizontal layout changes, so nothing under the
        // card (the Screenshot / Clear all row, the navigation bar) has to be moved.
        float secondaryShift = 0f;

        float targetScale = focusCardSize / taskSize * relativeScale;
        float targetDim = 0f;
        if (depth > 0f) {
            float t = Math.min(1f, depth / HOS_DECK_DEPTH);
            targetDim = HOS_MAX_DIM * (1f - (float) Math.pow(1f - t, HOS_DIM_EXPONENT));
        }
        // MiuiHome stacking: newer cards draw above the focused one, older cards below it and
        // below each other, independent of the child order (which is reversed for RTL pages).
        // The focused card is not singled out - the cards are simply stacked by age.
        float targetElevation = -HOS_ELEVATION_STEP
                * Math.max(-2f, Math.min((float) HOS_DECK_DEPTH, depth));

        scale = 1f + (targetScale - 1f) * progress;
        translation = primaryShift * progress;
        secondaryTranslation = secondaryShift * progress;
        elevation = targetElevation * progress;
        dim = targetDim * progress;
    }

    /**
     * Swipe response curve of the deck: {@code depth + HOS_SWIPE_TWIST * sin(2*pi*depth)}.
     * Smooth everywhere, strictly increasing for the chosen amplitude and identical to the raw
     * depth on every integer page, so the rest places of the deck do not change at all.
     */
    private static float hyperOsTwist(float depth) {
        return depth + HOS_SWIPE_TWIST * (float) Math.sin(2.0 * Math.PI * depth);
    }

    /** Older-side edge of a card at {@code depth}, as a fraction of the window width. */
    private static float hyperOsEdge(float depth, float focusEdge) {
        if (depth <= -2f) {
            return HOS_OFF_EDGE + (-2f - depth) * (HOS_OFF_EDGE - HOS_NEWER_EDGE);
        }
        if (depth <= -1f) {
            return lerp(HOS_NEWER_EDGE, HOS_OFF_EDGE, -1f - depth);
        }
        if (depth <= 0f) {
            return lerp(focusEdge, HOS_NEWER_EDGE, -depth);
        }
        float one = Math.min(HOS_OLDER_EDGES[0], focusEdge);
        float two = Math.min(HOS_OLDER_EDGES[1], one);
        if (depth <= 1f) {
            return lerp(focusEdge, one, depth);
        }
        if (depth <= HOS_DECK_DEPTH) {
            return lerp(one, two, depth - 1f);
        }
        return two;
    }

    /** Scale of a card at {@code depth} relative to the focused card. */
    private static float hyperOsScale(float depth) {
        if (depth <= 0f) {
            return 1f;
        }
        if (depth <= 1f) {
            return lerp(1f, HOS_OLDER_SCALES[0], depth);
        }
        if (depth <= HOS_DECK_DEPTH) {
            return lerp(HOS_OLDER_SCALES[0], HOS_OLDER_SCALES[1], depth - 1f);
        }
        return HOS_OLDER_SCALES[1];
    }

    private static float lerp(float from, float to, float t) {
        return from + (to - from) * t;
    }
}

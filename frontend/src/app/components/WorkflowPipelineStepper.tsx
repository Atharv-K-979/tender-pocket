"use client";

import React from 'react';
import { Tender } from '@/lib/db';
import { PIPELINE_STEPS, isBrochurePending, isBrochureUploaded, resolveTenderStageDetails, shownStage } from '@/lib/tenderStatus';
import { CORRECTION_LOOK, correctionCircles } from '@/lib/corrections';
import { corrigendumMark } from '@/lib/corrigenda';
import { AlertCircle, Clock, CheckCircle2, ShieldCheck, Calculator, Lock } from 'lucide-react';

interface WorkflowPipelineStepperProps {
  tender: Tender;
  currentUser?: { username: string; role: string } | null;
  showStageTitle?: boolean;
  showActionBanner?: boolean;
  onActionClick?: () => void;
}

export default function WorkflowPipelineStepper({
  tender,
  currentUser,
  showStageTitle = true,
  showActionBanner = false,
  onActionClick
}: WorkflowPipelineStepperProps) {
  const stage = resolveTenderStageDetails(tender, currentUser?.role);
  const shown = shownStage(tender, stage);
  // The brochure runs alongside the pipeline, so it is shown as a badge, not as a step
  const brochurePending = isBrochurePending(tender);
  const brochureUploaded = isBrochureUploaded(tender);
  // Steps reopened for correction (orange) or to be checked again (amber); they lock the final submission
  const corrections = correctionCircles(tender);
  const corrigendumWaiting = corrigendumMark(tender) === 'WAITING' && !stage.isWon && !stage.isLost;

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '14px', width: '100%' }}>
      {showStageTitle && (
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
          <span style={{ fontSize: '11px', fontWeight: '700', color: 'var(--text-muted)', textTransform: 'uppercase', letterSpacing: '0.5px' }}>
            Current Stage: <strong style={{ color: shown.statusColor }}>{shown.stageName}</strong>
          </span>
          <div style={{ display: 'flex', alignItems: 'center', gap: '6px' }}>
            {(brochurePending || brochureUploaded) && (
              <span
                title="The Brochure Team uploads the brochure alongside the other steps. It does not block any step."
                style={{
                  fontSize: '10px',
                  fontWeight: '600',
                  padding: '2px 6px',
                  borderRadius: '8px',
                  backgroundColor: brochureUploaded ? 'rgba(16, 185, 129, 0.1)' : 'rgba(20, 184, 166, 0.1)',
                  color: brochureUploaded ? '#10b981' : '#14b8a6',
                  border: `1px solid ${brochureUploaded ? 'rgba(16, 185, 129, 0.3)' : 'rgba(20, 184, 166, 0.3)'}`
                }}
              >
                {brochureUploaded ? 'Brochure ✓' : 'Brochure Pending'}
              </span>
            )}
            {stage.isEmdSkipped && (
              <span style={{
                fontSize: '10px',
                fontWeight: '600',
                padding: '2px 6px',
                borderRadius: '8px',
                backgroundColor: 'rgba(16, 185, 129, 0.1)',
                color: '#10b981',
                border: '1px solid rgba(16, 185, 129, 0.3)'
              }}>
                EMD Exempt
              </span>
            )}
            <span style={{
              fontSize: '11px',
              fontWeight: '700',
              padding: '2px 8px',
              borderRadius: '10px',
              backgroundColor: shown.badgeBg,
              color: shown.statusColor,
              border: `1px solid ${shown.badgeBorder}`
            }}>
              {shown.shortStage}
            </span>
          </div>
        </div>
      )}

      {/* Stepper track */}
      <div style={{ display: 'flex', alignItems: 'flex-start', justifyContent: 'space-between', position: 'relative', padding: '0 6px', margin: '4px 0' }}>
        {/* Inactive base line connecting 1 to 7 */}
        <div style={{
          position: 'absolute',
          top: '12px',
          left: '16px',
          right: '16px',
          height: '2px',
          backgroundColor: 'var(--border-color)',
          zIndex: 0
        }} />

        {/* Active filled line */}
        <div style={{
          position: 'absolute',
          top: '12px',
          left: '16px',
          width: `${shown.progressPercent}%`,
          height: '2px',
          backgroundColor: stage.isWon ? '#10b981' : stage.isLost ? '#ef4444' : 'var(--primary)',
          zIndex: 0,
          transition: 'width 0.3s ease'
        }} />

        {PIPELINE_STEPS.map((step, idx) => {
          const isDone = stage.stepCompleted[idx];
          const isCurrent = shown.currentStepIndex === idx && !stage.isWon && !stage.isLost;
          const isDualTrackStep = step.num === 5;
          const isSubmitStep = step.num === 6;
          const correction = corrections.get(step.num);
          const look = correction ? CORRECTION_LOOK[correction] : null;

          return (
            <div key={step.num} style={{ display: 'flex', flexDirection: 'column', alignItems: 'center', zIndex: 1, minWidth: '44px' }}>
              <div style={{
                width: '24px',
                height: '24px',
                borderRadius: '50%',
                backgroundColor: look ? look.color : isDone ? '#10b981' : isCurrent ? 'var(--primary)' : 'var(--bg-card)',
                border: look ? `2px solid ${look.color}` : isDone ? '2px solid #10b981' : isCurrent ? '2px solid var(--primary)' : '2px solid var(--border-color)',
                color: look || isDone || isCurrent ? '#fff' : 'var(--text-muted)',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
                fontSize: '10px',
                fontWeight: '700',
                boxShadow: isCurrent ? '0 0 10px rgba(99, 102, 241, 0.45)' : undefined,
                transition: 'all 0.2s ease'
              }}>
                {look ? (correction === 'RECHECK' ? '!' : correction === 'QUEUED' ? step.num : '↺') : isDone ? '✓' : isSubmitStep && (!stage.canFinalSubmit || corrections.size > 0 || corrigendumWaiting) ? <Lock size={11} /> : step.num}
              </div>
              <span style={{
                fontSize: '9.5px',
                marginTop: '4px',
                fontWeight: isCurrent ? '700' : isDone ? '600' : '500',
                color: isCurrent ? 'var(--text-primary)' : isDone ? 'var(--text-primary)' : 'var(--text-muted)',
                textAlign: 'center',
                whiteSpace: 'nowrap'
              }}>
                {step.short}
              </span>
              {look && (
                <span style={{ fontSize: '9px', fontWeight: 700, color: look.color, whiteSpace: 'nowrap' }}>{look.label}</span>
              )}
            </div>
          );
        })}
      </div>

      {/* Dual Track Split Pill Indicator (When in Step 5 or Step 6) */}
      {(stage.currentStepIndex === 4 || stage.currentStepIndex === 5) && !stage.isWon && !stage.isLost && (
        <div style={{
          display: 'flex',
          gap: '8px',
          alignItems: 'center',
          justifyContent: 'center',
          padding: '6px 12px',
          borderRadius: '8px',
          background: 'rgba(255, 255, 255, 0.03)',
          border: '1px solid var(--border-color)',
          fontSize: '11px'
        }}>
          <div style={{
            display: 'flex',
            alignItems: 'center',
            gap: '4px',
            color: stage.isPricingApproved ? '#10b981' : 'var(--text-muted)',
            fontWeight: stage.isPricingApproved ? '700' : '500'
          }}>
            <Calculator size={13} />
            <span>Track A: Commercial Quote {stage.isPricingApproved ? '✓' : '(Pending)'}</span>
          </div>
          <span style={{ color: 'var(--border-color)' }}>•</span>
          <div style={{
            display: 'flex',
            alignItems: 'center',
            gap: '4px',
            color: stage.isDocsVerified ? '#10b981' : 'var(--text-muted)',
            fontWeight: stage.isDocsVerified ? '700' : '500'
          }}>
            <ShieldCheck size={13} />
            <span>Track B: Folder Audit {stage.isDocsVerified ? '✓' : '(Pending)'}</span>
          </div>
        </div>
      )}

      {/* A corrigendum nobody answered yet locks the submission, whatever the step */}
      {showActionBanner && corrigendumWaiting && (
        <div style={{ display: 'flex', alignItems: 'center', gap: '10px', padding: '12px 16px', borderRadius: '10px', background: 'rgba(245, 158, 11, 0.08)', border: '1px solid rgba(245, 158, 11, 0.35)', marginTop: '2px' }}>
          <AlertCircle size={18} color="#f59e0b" style={{ flexShrink: 0 }} />
          <div style={{ display: 'flex', flexDirection: 'column' }}>
            <span style={{ fontSize: '13px', fontWeight: '700', color: 'var(--text-primary)' }}>Corrigendum: waiting for MIS Team or Admin</span>
            <span style={{ fontSize: '11.5px', color: 'var(--text-muted)', marginTop: '2px' }}>
              Final submission is locked until they choose to reopen from step 1 or to continue without change.
            </span>
          </div>
        </div>
      )}

      {/* Open corrections come before the usual next action */}
      {showActionBanner && corrections.size > 0 && (
        <div style={{ display: 'flex', alignItems: 'center', gap: '10px', padding: '12px 16px', borderRadius: '10px', background: 'rgba(249, 115, 22, 0.08)', border: '1px solid rgba(249, 115, 22, 0.35)', marginTop: '2px' }}>
          <AlertCircle size={18} color="#f97316" style={{ flexShrink: 0 }} />
          <div style={{ display: 'flex', flexDirection: 'column' }}>
            <span style={{ fontSize: '13px', fontWeight: '700', color: 'var(--text-primary)' }}>
              {PIPELINE_STEPS.filter(s => corrections.has(s.num)).map(s => `${s.short}: ${CORRECTION_LOOK[corrections.get(s.num)!].label.toLowerCase()}`).join(' · ')}
            </span>
            <span style={{ fontSize: '11.5px', color: 'var(--text-muted)', marginTop: '2px' }}>
              Final submission is locked until every step is checked. All other work is kept.
            </span>
          </div>
        </div>
      )}

      {/* Action / Blocker Callout Banner */}
      {showActionBanner && corrections.size === 0 && (
        <div style={{
          display: 'flex',
          justifyContent: 'space-between',
          alignItems: 'center',
          flexWrap: 'wrap',
          gap: '12px',
          padding: '12px 16px',
          borderRadius: '10px',
          background: stage.badgeBg,
          border: `1px solid ${stage.badgeBorder}`,
          marginTop: '2px'
        }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: '10px', minWidth: '220px', flex: 1 }}>
            {stage.isWon ? (
              <CheckCircle2 size={18} color={stage.statusColor} />
            ) : stage.needsAction ? (
              <AlertCircle size={18} color={stage.statusColor} />
            ) : (
              <Clock size={18} color={stage.statusColor} />
            )}
            <div style={{ display: 'flex', flexDirection: 'column' }}>
              <span style={{ fontSize: '13px', fontWeight: '700', color: 'var(--text-primary)' }}>
                {stage.actionTitle}
              </span>
              <span style={{ fontSize: '11.5px', color: 'var(--text-muted)', marginTop: '2px' }}>
                {stage.actionDesc}
              </span>
            </div>
          </div>

          {onActionClick && stage.actionButtonText && (
            <button
              onClick={onActionClick}
              style={{
                backgroundColor: stage.statusColor,
                color: '#fff',
                border: 'none',
                borderRadius: '6px',
                padding: '7px 14px',
                fontSize: '11.5px',
                fontWeight: '600',
                cursor: 'pointer',
                boxShadow: `0 2px 8px ${stage.badgeBorder}`,
                transition: 'opacity 0.2s ease',
                whiteSpace: 'nowrap'
              }}
              onMouseEnter={(e) => { e.currentTarget.style.opacity = '0.9'; }}
              onMouseLeave={(e) => { e.currentTarget.style.opacity = '1'; }}
            >
              {stage.actionButtonText}
            </button>
          )}
        </div>
      )}
    </div>
  );
}

import React, { useEffect, useState } from 'react';
import { BatchExecutionSummary, BatchJob, CronPreviewResponse, EnvironmentType } from '../types';
import {
  fetchBatchJobs,
  createBatchJob,
  updateBatchJob,
  toggleBatchJob,
  deleteBatchJob,
  triggerBatchJob,
  stopBatchExecution,
  fetchBatchExecutions,
  previewCron,
} from '../api/client';
import {
  Clock,
  Play,
  Square,
  Power,
  Plus,
  Edit2,
  Trash2,
  RefreshCw,
  Check,
  AlertTriangle,
  X,
  ShieldAlert,
  Lock,
  Activity,
  History,
  Server,
  Calendar,
} from 'lucide-react';

interface BatchManagementProps {
  projectKey: string;
  envType: EnvironmentType;
  canWrite: boolean;
}

const CRON_PRESETS = [
  { label: '매 10초 (테스트용)', cron: '*/10 * * * * *' },
  { label: '매 1분', cron: '0 * * * * *' },
  { label: '매 30분', cron: '0 */30 * * * *' },
  { label: '매일 새벽 02:00', cron: '0 0 2 * * *' },
  { label: '수동 전용 (스케줄 없음)', cron: '' },
];

export const BatchManagementPage: React.FC<BatchManagementProps> = ({
  projectKey,
  envType,
  canWrite,
}) => {
  const [jobs, setJobs] = useState<BatchJob[]>([]);
  const [executions, setExecutions] = useState<BatchExecutionSummary[]>([]);
  const [selectedJobFilter, setSelectedJobFilter] = useState<string>('');
  const [loading, setLoading] = useState(true);
  const [autoRefresh, setAutoRefresh] = useState(true);
  const [actionMsg, setActionMsg] = useState<{ type: 'success' | 'error'; text: string } | null>(null);

  // Create / Edit Job Modal State
  const [showJobModal, setShowJobModal] = useState(false);
  const [isEditing, setIsEditing] = useState(false);
  const [formJobKey, setFormJobKey] = useState('');
  const [formJobName, setFormJobName] = useState('');
  const [formDesc, setFormDesc] = useState('');
  const [formCron, setFormCron] = useState('');
  const [formAllowConcurrent, setFormAllowConcurrent] = useState(false);
  const [formDefaultParams, setFormDefaultParams] = useState('{}');
  const [cronPreview, setCronPreview] = useState<CronPreviewResponse | null>(null);

  // Manual Trigger Modal State
  const [showTriggerModal, setShowTriggerModal] = useState(false);
  const [triggerTargetJob, setTriggerTargetJob] = useState<BatchJob | null>(null);
  const [triggerParamsJson, setTriggerParamsJson] = useState('{}');
  const [triggerReason, setTriggerReason] = useState('');

  // Kill-Switch Safeguard Modal State
  const [showKillSwitchModal, setShowKillSwitchModal] = useState(false);
  const [killSwitchTargetJob, setKillSwitchTargetJob] = useState<BatchJob | null>(null);
  const [killSwitchReason, setKillSwitchReason] = useState('');
  const [killSwitchConfirmKey, setKillSwitchConfirmKey] = useState('');

  const loadAll = async (silent = false) => {
    if (!silent) setLoading(true);
    try {
      const [jobList, execList] = await Promise.all([
        fetchBatchJobs(projectKey, envType),
        fetchBatchExecutions(projectKey, envType, selectedJobFilter || undefined, 30),
      ]);
      setJobs(jobList);
      setExecutions(execList);
    } finally {
      if (!silent) setLoading(false);
    }
  };

  useEffect(() => {
    loadAll();
  }, [projectKey, envType, selectedJobFilter]);

  useEffect(() => {
    if (!autoRefresh) return;
    const timer = setInterval(() => {
      loadAll(true);
    }, 3000);
    return () => clearInterval(timer);
  }, [autoRefresh, projectKey, envType, selectedJobFilter]);

  // Real-time Cron Preview inside modal
  useEffect(() => {
    if (!showJobModal) return;
    const timer = setTimeout(() => {
      previewCron(formCron).then(setCronPreview);
    }, 250);
    return () => clearTimeout(timer);
  }, [formCron, showJobModal]);

  const handleOpenCreate = () => {
    if (!canWrite) return;
    setIsEditing(false);
    setFormJobKey('');
    setFormJobName('');
    setFormDesc('');
    setFormCron('0 0 2 * * *');
    setFormAllowConcurrent(false);
    setFormDefaultParams('{}');
    setCronPreview(null);
    setShowJobModal(true);
  };

  const handleOpenEdit = (job: BatchJob) => {
    if (!canWrite) return;
    setIsEditing(true);
    setFormJobKey(job.jobKey);
    setFormJobName(job.jobName);
    setFormDesc(job.description || '');
    setFormCron(job.cronExpression || '');
    setFormAllowConcurrent(job.allowConcurrent);
    setFormDefaultParams(job.defaultParamsJson || '{}');
    setCronPreview(null);
    setShowJobModal(true);
  };

  const handleSubmitJob = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canWrite) return;
    setActionMsg(null);

    try {
      if (isEditing) {
        await updateBatchJob(projectKey, envType, formJobKey, {
          jobName: formJobName,
          description: formDesc,
          cronExpression: formCron,
          allowConcurrent: formAllowConcurrent,
          defaultParamsJson: formDefaultParams,
        });
        setActionMsg({
          type: 'success',
          text: `'${formJobName}' (${formJobKey}) 설정 및 Cron 스케줄이 DB에 저장되었습니다. 워커가 5초 내 새 스케줄을 자동 반영합니다.`,
        });
      } else {
        await createBatchJob(projectKey, envType, {
          jobKey: formJobKey,
          jobName: formJobName,
          description: formDesc,
          cronExpression: formCron,
          enabled: true,
          allowConcurrent: formAllowConcurrent,
          defaultParamsJson: formDefaultParams,
        });
        setActionMsg({
          type: 'success',
          text: `신규 배치 잡 '${formJobName}' (${formJobKey})이 DB에 등록되었습니다.`,
        });
      }
      setShowJobModal(false);
      loadAll();
    } catch (err: any) {
      setActionMsg({ type: 'error', text: err.message });
    }
  };

  const handleOpenKillSwitchModal = (job: BatchJob) => {
    if (!canWrite) return;
    setKillSwitchTargetJob(job);
    setKillSwitchReason('');
    setKillSwitchConfirmKey('');
    setShowKillSwitchModal(true);
  };

  const handleSubmitKillSwitch = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canWrite || !killSwitchTargetJob) return;

    const isDisabling = killSwitchTargetJob.enabled;
    if (isDisabling) {
      if (!killSwitchReason.trim()) {
        setActionMsg({ type: 'error', text: '배치 실행 중지 사유를 반드시 입력해야 합니다.' });
        return;
      }
      if (killSwitchConfirmKey.trim() !== killSwitchTargetJob.jobKey) {
        setActionMsg({ type: 'error', text: '확인용 Job Key가 일치하지 않습니다.' });
        return;
      }
    }

    setActionMsg(null);
    try {
      const updated = await toggleBatchJob(
        projectKey,
        envType,
        killSwitchTargetJob.jobKey,
        killSwitchReason.trim()
      );
      setShowKillSwitchModal(false);
      setActionMsg({
        type: 'success',
        text: `배치 '${killSwitchTargetJob.jobName}'가 ${
          updated.enabled ? 'ACTIVE(정상 가동)' : 'KILLED(실행 차단)'
        } 상태로 전환되었습니다.`,
      });
      loadAll();
    } catch (err: any) {
      setActionMsg({ type: 'error', text: err.message });
    }
  };

  const handleDelete = async (job: BatchJob) => {
    if (!canWrite) return;
    if (!window.confirm(`정말로 배치 잡 '${job.jobName}' (${job.jobKey})를 DB에서 삭제하시겠습니까?`)) return;
    setActionMsg(null);
    try {
      await deleteBatchJob(projectKey, envType, job.jobKey);
      setActionMsg({ type: 'success', text: `배치 잡 '${job.jobName}'이 삭제되었습니다.` });
      if (selectedJobFilter === job.jobKey) setSelectedJobFilter('');
      loadAll();
    } catch (err: any) {
      setActionMsg({ type: 'error', text: err.message });
    }
  };

  const handleOpenTrigger = (job: BatchJob) => {
    if (!canWrite) return;
    setTriggerTargetJob(job);
    setTriggerParamsJson(job.defaultParamsJson || '{}');
    setTriggerReason('');
    setShowTriggerModal(true);
  };

  const handleSubmitTrigger = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canWrite || !triggerTargetJob) return;
    setActionMsg(null);
    try {
      const res = await triggerBatchJob(
        projectKey,
        envType,
        triggerTargetJob.jobKey,
        triggerParamsJson,
        triggerReason
      );
      setShowTriggerModal(false);
      setActionMsg({
        type: 'success',
        text: `[수동 실행 요청 완료] ${res.message} (Command ID: ${res.commandId})`,
      });
      loadAll();
    } catch (err: any) {
      setActionMsg({ type: 'error', text: err.message });
    }
  };

  const handleStopExecution = async (executionId: string) => {
    if (!canWrite) return;
    if (!window.confirm(`실행 중인 작업(${executionId})을 안전하게 중단하시겠습니까?`)) return;
    setActionMsg(null);
    try {
      await stopBatchExecution(projectKey, envType, executionId);
      setActionMsg({
        type: 'success',
        text: `실행(${executionId})에 대한 Graceful Stop 중단 명령이 워커로 전달되었습니다.`,
      });
      loadAll();
    } catch (err: any) {
      setActionMsg({ type: 'error', text: err.message });
    }
  };

  const renderStatusBadge = (status?: string) => {
    switch (status) {
      case 'COMPLETED':
        return (
          <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[11px] font-bold bg-emerald-50 text-emerald-700 border border-emerald-200">
            COMPLETED
          </span>
        );
      case 'RUNNING':
        return (
          <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[11px] font-bold bg-indigo-50 text-indigo-700 border border-indigo-200 animate-pulse">
            <RefreshCw size={11} className="animate-spin" />
            RUNNING
          </span>
        );
      case 'FAILED':
        return (
          <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[11px] font-bold bg-rose-50 text-rose-700 border border-rose-200">
            FAILED
          </span>
        );
      case 'STOPPED':
        return (
          <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[11px] font-bold bg-amber-50 text-amber-700 border border-amber-200">
            STOPPED
          </span>
        );
      case 'SKIPPED_LOCKED':
      case 'SKIPPED_KILL_SWITCH':
        return (
          <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[11px] font-bold bg-slate-100 text-slate-600 border border-slate-200">
            {status}
          </span>
        );
      default:
        return <span className="text-xs text-slate-400">이력 없음</span>;
    }
  };

  const runningCount = executions.filter((e) => e.status === 'RUNNING').length;
  const aliveWorkers = jobs.filter((j) => j.workerAlive).length;
  const disabledCount = jobs.filter((j) => !j.enabled).length;

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h2 className="text-xl font-bold text-slate-900 flex items-center gap-2">
            <Clock size={20} className="text-indigo-600" />
            분산 배치 거버넌스 (Batch Control Plane)
          </h2>
          <p className="text-sm text-slate-500">
            DB 기반 동적 Cron 스케줄 변경, Kill-Switch, 중앙 DB 분산 락 중복 실행 방지 및 Pull 기반 수동 실행/중단을 제어합니다.
          </p>
        </div>

        <div className="flex items-center gap-2">
          <button
            onClick={() => setAutoRefresh(!autoRefresh)}
            className={`px-3 py-1.5 rounded-lg text-xs font-semibold border flex items-center gap-1.5 transition-colors ${
              autoRefresh
                ? 'bg-emerald-50 border-emerald-200 text-emerald-700'
                : 'bg-white border-slate-200 text-slate-600'
            }`}
          >
            <RefreshCw size={13} className={autoRefresh ? 'animate-spin' : ''} />
            실시간 폴링 {autoRefresh ? 'ON' : 'OFF'}
          </button>

          {!canWrite ? (
            <span className="px-3 py-1.5 rounded-lg bg-amber-50 border border-amber-200 text-amber-800 text-xs font-semibold flex items-center gap-1.5 shadow-sm">
              <ShieldAlert size={14} className="text-amber-600" />
              읽기 전용 모드 (제어 권한 없음)
            </span>
          ) : (
            <button
              onClick={handleOpenCreate}
              className="px-4 py-2 bg-indigo-600 hover:bg-indigo-700 text-white rounded-lg text-xs font-bold flex items-center gap-1.5 shadow-sm transition-all"
            >
              <Plus size={15} />
              새 배치 잡 등록
            </button>
          )}
        </div>
      </div>

      {/* Action Message */}
      {actionMsg && (
        <div
          className={`p-4 rounded-xl flex items-center justify-between text-xs font-medium border ${
            actionMsg.type === 'success'
              ? 'bg-emerald-50 text-emerald-800 border-emerald-200'
              : 'bg-rose-50 text-rose-800 border-rose-200'
          }`}
        >
          <div className="flex items-center gap-2">
            {actionMsg.type === 'success' ? <Check size={16} /> : <AlertTriangle size={16} />}
            <span>{actionMsg.text}</span>
          </div>
          <button onClick={() => setActionMsg(null)} className="text-slate-400 hover:text-slate-600">
            <X size={14} />
          </button>
        </div>
      )}

      {/* Persistent Warning Banner when any job is KILLED */}
      {disabledCount > 0 && (
        <div className="p-4 rounded-xl bg-rose-50 border border-rose-300 flex flex-col sm:flex-row sm:items-center justify-between gap-3 shadow-sm">
          <div className="flex items-start gap-2.5 text-xs text-rose-900">
            <AlertTriangle size={18} className="text-rose-600 shrink-0 mt-0.5" />
            <div>
              <p className="font-bold text-rose-800">
                주의: 현재 {disabledCount}개의 배치 잡이 Kill-Switch(KILLED) 상태입니다.
              </p>
              <p className="text-[11px] text-rose-700 mt-0.5">
                중지된 배치는 정기 Cron 스케줄 및 수동 실행이 모두 차단됩니다. 점검/테스트 완료 후 반드시 다시 활성화해주세요.
              </p>
              <div className="flex flex-wrap gap-1.5 mt-2">
                {jobs
                  .filter((j) => !j.enabled)
                  .map((j) => (
                    <span
                      key={j.jobKey}
                      className="px-2 py-0.5 rounded bg-white border border-rose-200 font-mono text-[11px] font-bold text-rose-700"
                    >
                      {j.jobKey} ({j.jobName})
                    </span>
                  ))}
              </div>
            </div>
          </div>
        </div>
      )}

      {/* KPI Summary Cards */}
      <div className="grid grid-cols-2 md:grid-cols-4 gap-4">
        <div className="bg-white p-4 rounded-xl border border-slate-200 shadow-sm">
          <p className="text-[11px] font-bold text-slate-400 uppercase">등록된 배치 잡 (DB)</p>
          <p className="text-2xl font-black text-slate-900 mt-1">{jobs.length}</p>
        </div>
        <div className="bg-white p-4 rounded-xl border border-slate-200 shadow-sm">
          <p className="text-[11px] font-bold text-slate-400 uppercase">워커 핸들러 연결</p>
          <p className="text-2xl font-black text-emerald-600 mt-1">
            {aliveWorkers} <span className="text-xs font-semibold text-slate-400">/ {jobs.length}</span>
          </p>
        </div>
        <div className="bg-white p-4 rounded-xl border border-slate-200 shadow-sm">
          <p className="text-[11px] font-bold text-slate-400 uppercase">현재 실행 중 (RUNNING)</p>
          <p className="text-2xl font-black text-indigo-600 mt-1">{runningCount}</p>
        </div>
        <div className="bg-white p-4 rounded-xl border border-slate-200 shadow-sm">
          <p className="text-[11px] font-bold text-slate-400 uppercase">Kill-Switch 중지됨</p>
          <p className="text-2xl font-black text-rose-600 mt-1">{disabledCount}</p>
        </div>
      </div>

      {/* Batch Jobs Table */}
      <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
        <div className="px-6 py-4 border-b border-slate-100 flex justify-between items-center bg-slate-50/50">
          <div className="flex items-center gap-2 font-bold text-xs text-slate-700">
            <Calendar size={16} className="text-indigo-600" />
            배치 잡 마스터 & 동적 스케줄 제어 (Strict DB-First)
          </div>
          <span className="text-[11px] text-slate-400">
            DB에 등록된 Job Key만 워커에서 실행되며, Cron 수정 시 재배포 없이 5초 내 반영됩니다.
          </span>
        </div>

        {loading ? (
          <div className="py-12 text-center text-xs text-slate-400">배치 정보를 불러오는 중...</div>
        ) : jobs.length === 0 ? (
          <div className="p-12 text-center space-y-2">
            <Clock size={32} className="mx-auto text-slate-300" />
            <p className="text-sm font-semibold text-slate-600">등록된 배치 잡이 없습니다.</p>
            <p className="text-xs text-slate-400">
              워커 코드의 @DaramBatchJob(key)와 매칭할 배치를 먼저 DB에 등록하세요.
            </p>
          </div>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 uppercase tracking-wider font-semibold">
                <tr>
                  <th className="px-5 py-3.5">배치 정보 (Job Key / Name)</th>
                  <th className="px-5 py-3.5">동적 Cron 스케줄</th>
                  <th className="px-5 py-3.5">워커 & 락 상태</th>
                  <th className="px-5 py-3.5">최근 실행</th>
                  <th className="px-5 py-3.5">Kill-Switch</th>
                  <th className="px-5 py-3.5 text-right">제어 / 관리</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 text-slate-700">
                {jobs.map((job) => (
                  <tr key={job.jobKey} className="hover:bg-slate-50 transition-colors">
                    <td className="px-5 py-4 max-w-xs">
                      <div className="flex items-center gap-2">
                        <span className="font-bold text-slate-900 text-sm">{job.jobName}</span>
                        <span className="font-mono text-[10px] bg-slate-100 text-slate-500 px-1.5 py-0.5 rounded">
                          v{job.configVersion}
                        </span>
                      </div>
                      <p className="font-mono text-[11px] text-indigo-600 font-semibold mt-0.5">{job.jobKey}</p>
                      {job.description && (
                        <p className="text-[11px] text-slate-500 mt-1 line-clamp-2">{job.description}</p>
                      )}
                    </td>

                    <td className="px-5 py-4">
                      {job.cronExpression ? (
                        <span className="font-mono font-bold text-slate-800 bg-indigo-50 border border-indigo-100 px-2.5 py-1 rounded-md inline-block">
                          {job.cronExpression}
                        </span>
                      ) : (
                        <span className="text-[11px] text-slate-400 italic bg-slate-100 px-2 py-0.5 rounded">
                          수동 실행 전용
                        </span>
                      )}
                      {job.allowConcurrent && (
                        <div className="text-[10px] text-amber-600 font-semibold mt-1">동시 실행 허용</div>
                      )}
                    </td>

                    <td className="px-5 py-4 space-y-1.5">
                      <div>
                        {job.workerAlive ? (
                          <span className="inline-flex items-center gap-1.5 text-[11px] font-bold text-emerald-700 bg-emerald-50 px-2 py-0.5 rounded-full">
                            <span className="w-1.5 h-1.5 rounded-full bg-emerald-500 animate-pulse" />
                            워커 활성 연결됨
                          </span>
                        ) : (
                          <span className="inline-flex items-center gap-1.5 text-[11px] font-semibold text-slate-500 bg-slate-100 px-2 py-0.5 rounded-full">
                            <Server size={11} />
                            워커 대기/미연결
                          </span>
                        )}
                      </div>
                      {job.currentLockOwner && (
                        <div className="inline-flex items-center gap-1 text-[10px] font-mono text-amber-700 bg-amber-50 border border-amber-200 px-2 py-0.5 rounded">
                          <Lock size={10} />
                          Lock: {job.currentLockOwner}
                        </div>
                      )}
                    </td>

                    <td className="px-5 py-4 space-y-1">
                      {job.lastExecution ? (
                        <>
                          <div>{renderStatusBadge(job.lastExecution.status)}</div>
                          <div className="text-[10px] text-slate-400 font-mono">
                            {new Date(job.lastExecution.startedAt).toLocaleString('ko-KR')}
                          </div>
                        </>
                      ) : (
                        <span className="text-[11px] text-slate-400">실행 이력 없음</span>
                      )}
                    </td>

                    <td className="px-5 py-4">
                      {canWrite ? (
                        <button
                          onClick={() => handleOpenKillSwitchModal(job)}
                          title={job.enabled ? '배치 일시 중지 (2단계 확인 필요)' : '배치 다시 활성화'}
                          className={`px-2.5 py-1 rounded-full text-[11px] font-bold inline-flex items-center gap-1 border transition-all ${
                            job.enabled
                              ? 'bg-emerald-50 text-emerald-700 border-emerald-200 hover:bg-emerald-100'
                              : 'bg-rose-50 text-rose-700 border-rose-200 hover:bg-rose-100'
                          }`}
                        >
                          <Power size={12} />
                          {job.enabled ? 'ACTIVE' : 'KILLED'}
                        </button>
                      ) : (
                        <span
                          className={`px-2.5 py-1 rounded-full text-[11px] font-bold inline-flex items-center gap-1 ${
                            job.enabled ? 'bg-emerald-50 text-emerald-700' : 'bg-rose-50 text-rose-700'
                          }`}
                        >
                          {job.enabled ? 'ACTIVE' : 'KILLED'}
                        </span>
                      )}
                    </td>

                    <td className="px-5 py-4 text-right">
                      <div className="flex items-center justify-end gap-1.5">
                        <button
                          onClick={() => setSelectedJobFilter(selectedJobFilter === job.jobKey ? '' : job.jobKey)}
                          className={`px-2 py-1.5 rounded-lg text-[11px] font-semibold border transition-colors ${
                            selectedJobFilter === job.jobKey
                              ? 'bg-indigo-600 text-white border-indigo-600'
                              : 'bg-white text-slate-600 border-slate-200 hover:bg-slate-50'
                          }`}
                          title="이 잡의 실행 이력만 필터링"
                        >
                          이력
                        </button>
                        {canWrite && (
                          <>
                            <button
                              onClick={() => handleOpenTrigger(job)}
                              disabled={!job.enabled}
                              className="px-2.5 py-1.5 bg-indigo-600 hover:bg-indigo-700 text-white rounded-lg text-[11px] font-bold inline-flex items-center gap-1 shadow-sm disabled:opacity-40"
                              title="파라미터를 지정해 즉시 수동 실행"
                            >
                              <Play size={11} />
                              수동 실행
                            </button>
                            <button
                              onClick={() => handleOpenEdit(job)}
                              className="p-1.5 text-slate-600 hover:text-indigo-600 hover:bg-slate-100 rounded-lg border border-slate-200"
                              title="이름, 설명, Cron 스케줄 수정"
                            >
                              <Edit2 size={13} />
                            </button>
                            <button
                              onClick={() => handleDelete(job)}
                              className="p-1.5 text-slate-400 hover:text-rose-600 hover:bg-rose-50 rounded-lg"
                              title="배치 잡 삭제"
                            >
                              <Trash2 size={13} />
                            </button>
                          </>
                        )}
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>

      {/* Execution History Section */}
      <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
        <div className="px-6 py-4 border-b border-slate-100 flex justify-between items-center bg-slate-50/50">
          <div className="flex items-center gap-2 font-bold text-xs text-slate-700">
            <History size={16} className="text-indigo-600" />
            실시간 배치 실행 이력 & 감사 추적
            {selectedJobFilter && (
              <span className="ml-2 px-2 py-0.5 bg-indigo-100 text-indigo-700 rounded-full font-mono text-[11px] flex items-center gap-1">
                필터: {selectedJobFilter}
                <button onClick={() => setSelectedJobFilter('')} className="hover:text-indigo-900">
                  ✕
                </button>
              </span>
            )}
          </div>
          <span className="text-[11px] text-slate-400">최근 30건 표시</span>
        </div>

        {executions.length === 0 ? (
          <div className="py-10 text-center text-xs text-slate-400">실행 이력이 아직 없습니다.</div>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 uppercase tracking-wider font-semibold">
                <tr>
                  <th className="px-5 py-3">상태</th>
                  <th className="px-5 py-3">Job Key / Execution ID</th>
                  <th className="px-5 py-3">트리거 / 실행자</th>
                  <th className="px-5 py-3">워커 인스턴스</th>
                  <th className="px-5 py-3">처리 단위 (성공/실패) · 업무 지표</th>
                  <th className="px-5 py-3">시작/종료 시각</th>
                  {canWrite && <th className="px-5 py-3 text-right">제어</th>}
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 text-slate-700">
                {executions.map((exec) => (
                  <tr key={exec.executionId} className="hover:bg-slate-50">
                    <td className="px-5 py-3.5">{renderStatusBadge(exec.status)}</td>
                    <td className="px-5 py-3.5">
                      <div className="font-mono font-bold text-slate-900">{exec.jobKey}</div>
                      <div className="font-mono text-[10px] text-slate-400">{exec.executionId}</div>
                      {exec.errorMessage && (
                        <div className="mt-1 text-[11px] text-rose-600 bg-rose-50 px-2 py-1 rounded border border-rose-100 max-w-md break-all">
                          {exec.errorMessage}
                        </div>
                      )}
                    </td>
                    <td className="px-5 py-3.5">
                      <span
                        className={`text-[10px] font-bold px-1.5 py-0.5 rounded ${
                          exec.triggerType === 'MANUAL'
                            ? 'bg-amber-50 text-amber-700 border border-amber-200'
                            : 'bg-slate-100 text-slate-600'
                        }`}
                      >
                        {exec.triggerType}
                      </span>
                      <div className="font-mono text-[11px] text-slate-700 mt-1">{exec.triggeredBy}</div>
                    </td>
                    <td className="px-5 py-3.5 font-mono text-[11px] text-slate-500">
                      {exec.instanceId || '-'}
                    </td>
                    <td className="px-5 py-3.5 font-mono">
                      <span className="font-bold text-slate-800">{exec.processedCount}</span>건{' '}
                      <span className="text-[11px] text-emerald-600">(성공 {exec.successCount}</span> /{' '}
                      <span className="text-[11px] text-rose-600">실패 {exec.failCount})</span>
                      {exec.metrics && Object.keys(exec.metrics).length > 0 && (
                        <div className="mt-1.5 flex flex-wrap gap-1">
                          {Object.entries(exec.metrics).map(([name, value]) => (
                            <span
                              key={name}
                              className="text-[10px] px-1.5 py-0.5 rounded bg-indigo-50 text-indigo-700 border border-indigo-100"
                            >
                              {name} <span className="font-bold">{Number(value).toLocaleString('ko-KR')}</span>
                            </span>
                          ))}
                        </div>
                      )}
                    </td>
                    <td className="px-5 py-3.5 font-mono text-[11px] text-slate-500">
                      <div>시작: {new Date(exec.startedAt).toLocaleString('ko-KR')}</div>
                      {exec.finishedAt && (
                        <div>종료: {new Date(exec.finishedAt).toLocaleString('ko-KR')}</div>
                      )}
                    </td>
                    {canWrite && (
                      <td className="px-5 py-3.5 text-right">
                        {exec.status === 'RUNNING' && (
                          <button
                            onClick={() => handleStopExecution(exec.executionId)}
                            className="px-2.5 py-1 bg-rose-600 hover:bg-rose-700 text-white rounded-lg text-[11px] font-bold inline-flex items-center gap-1 shadow-sm"
                          >
                            <Square size={10} />
                            강제 중단
                          </button>
                        )}
                      </td>
                    )}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>

      {/* Modal: Create / Edit Batch Job (including dynamic Cron) */}
      {showJobModal && (
        <div className="fixed inset-0 bg-slate-900/50 backdrop-blur-sm z-50 flex items-center justify-center p-4">
          <div className="bg-white rounded-2xl max-w-xl w-full p-6 shadow-2xl border border-slate-200 space-y-4 max-h-[90vh] overflow-y-auto">
            <div className="flex justify-between items-center pb-3 border-b border-slate-100">
              <h3 className="font-bold text-slate-900 text-base flex items-center gap-2">
                <Clock size={18} className="text-indigo-600" />
                {isEditing ? `배치 잡 설정 및 Cron 수정 (${formJobKey})` : '새 배치 잡 마스터 등록'}
              </h3>
              <button onClick={() => setShowJobModal(false)} className="text-slate-400 hover:text-slate-600">
                ✕
              </button>
            </div>

            <form onSubmit={handleSubmitJob} className="space-y-4">
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">
                  Job Key (워커의 @DaramBatchJob(key) 식별자) *
                </label>
                <input
                  type="text"
                  required
                  disabled={isEditing}
                  value={formJobKey}
                  onChange={(e) => setFormJobKey(e.target.value)}
                  placeholder="예: daily-settlement"
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs font-mono text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500 disabled:opacity-60"
                />
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">배치 이름 (Name) *</label>
                <input
                  type="text"
                  required
                  value={formJobName}
                  onChange={(e) => setFormJobName(e.target.value)}
                  placeholder="예: 일일 가맹점 정산 배치"
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">설명 (Description)</label>
                <textarea
                  rows={2}
                  value={formDesc}
                  onChange={(e) => setFormDesc(e.target.value)}
                  placeholder="배치의 목적과 처리 내용을 입력하세요."
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>

              <div className="p-3.5 bg-slate-50 rounded-xl border border-slate-200 space-y-2.5">
                <label className="block text-xs font-bold text-slate-800">
                  Spring 6필드 Cron 표현식 (초 분 시 일 월 요일)
                </label>
                <input
                  type="text"
                  value={formCron}
                  onChange={(e) => setFormCron(e.target.value)}
                  placeholder="예: 0 0 2 * * * (비워두면 수동 실행 전용)"
                  className="w-full px-3 py-2 bg-white border border-slate-300 rounded-lg text-xs font-mono font-bold text-indigo-700 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />

                {/* Presets */}
                <div className="flex flex-wrap gap-1.5">
                  {CRON_PRESETS.map((p) => (
                    <button
                      type="button"
                      key={p.label}
                      onClick={() => setFormCron(p.cron)}
                      className="px-2 py-1 bg-white hover:bg-indigo-50 border border-slate-200 hover:border-indigo-300 rounded text-[11px] font-medium text-slate-700 transition-colors"
                    >
                      {p.label}
                    </button>
                  ))}
                </div>

                {/* Live Cron Preview */}
                {cronPreview && (
                  <div
                    className={`p-2.5 rounded-lg text-[11px] border ${
                      cronPreview.valid
                        ? 'bg-emerald-50 border-emerald-200 text-emerald-800'
                        : 'bg-rose-50 border-rose-200 text-rose-800'
                    }`}
                  >
                    <p className="font-bold">{cronPreview.message}</p>
                    {cronPreview.nextExecutionTimes && cronPreview.nextExecutionTimes.length > 0 && (
                      <div className="mt-1 space-y-0.5 font-mono text-[10px]">
                        <p className="text-emerald-700 font-semibold">예정 실행 시각 (미리보기):</p>
                        {cronPreview.nextExecutionTimes.map((t, idx) => (
                          <div key={idx}>• {t}</div>
                        ))}
                      </div>
                    )}
                  </div>
                )}
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">
                  기본 실행 파라미터 (Default Params JSON)
                </label>
                <textarea
                  rows={2}
                  value={formDefaultParams}
                  onChange={(e) => setFormDefaultParams(e.target.value)}
                  placeholder='{"targetDate":"2026-12-01"}'
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs font-mono text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>

              <label className="flex items-center gap-2 cursor-pointer text-xs text-slate-700">
                <input
                  type="checkbox"
                  checked={formAllowConcurrent}
                  onChange={(e) => setFormAllowConcurrent(e.target.checked)}
                  className="rounded text-indigo-600 focus:ring-indigo-500 h-4 w-4"
                />
                <span>분산 락 우회: 다중 워커 인스턴스 동시 실행 허용 (기본값: 해제 - 중복 실행 차단)</span>
              </label>

              <div className="pt-3 flex justify-end gap-2 border-t border-slate-100">
                <button
                  type="button"
                  onClick={() => setShowJobModal(false)}
                  className="px-4 py-2 text-xs font-bold text-slate-600 hover:bg-slate-100 rounded-xl"
                >
                  취소
                </button>
                <button
                  type="submit"
                  disabled={cronPreview !== null && !cronPreview.valid}
                  className="px-4 py-2 bg-indigo-600 hover:bg-indigo-700 text-white rounded-xl text-xs font-bold shadow-lg shadow-indigo-600/30 disabled:opacity-50"
                >
                  {isEditing ? '변경사항 저장 (즉시 동기화)' : '배치 잡 등록'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      {/* Modal: Manual Trigger */}
      {showTriggerModal && triggerTargetJob && (
        <div className="fixed inset-0 bg-slate-900/50 backdrop-blur-sm z-50 flex items-center justify-center p-4">
          <div className="bg-white rounded-2xl max-w-md w-full p-6 shadow-2xl border border-slate-200 space-y-4">
            <div className="flex justify-between items-center pb-3 border-b border-slate-100">
              <h3 className="font-bold text-slate-900 text-base flex items-center gap-2">
                <Activity size={18} className="text-indigo-600" />
                수동 배치 실행 트리거
              </h3>
              <button onClick={() => setShowTriggerModal(false)} className="text-slate-400 hover:text-slate-600">
                ✕
              </button>
            </div>

            <div className="p-3 bg-indigo-50/70 rounded-xl border border-indigo-100 text-xs">
              <p className="font-bold text-indigo-900">{triggerTargetJob.jobName}</p>
              <p className="font-mono text-[11px] text-indigo-600">{triggerTargetJob.jobKey}</p>
            </div>

            <form onSubmit={handleSubmitTrigger} className="space-y-4">
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">
                  실행 파라미터 (JSON)
                </label>
                <textarea
                  rows={3}
                  value={triggerParamsJson}
                  onChange={(e) => setTriggerParamsJson(e.target.value)}
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs font-mono text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">
                  실행 사유 (금융 감사 로그 기록용)
                </label>
                <input
                  type="text"
                  value={triggerReason}
                  onChange={(e) => setTriggerReason(e.target.value)}
                  placeholder="예: 12월 1일 장애 복구용 재정산 수행"
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>

              <div className="pt-3 flex justify-end gap-2 border-t border-slate-100">
                <button
                  type="button"
                  onClick={() => setShowTriggerModal(false)}
                  className="px-4 py-2 text-xs font-bold text-slate-600 hover:bg-slate-100 rounded-xl"
                >
                  취소
                </button>
                <button
                  type="submit"
                  className="px-4 py-2 bg-indigo-600 hover:bg-indigo-700 text-white rounded-xl text-xs font-bold flex items-center gap-1.5 shadow-lg shadow-indigo-600/30"
                >
                  <Play size={13} />
                  즉시 실행 요청
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      {/* Modal: Kill-Switch 2-Step Safeguard */}
      {showKillSwitchModal && killSwitchTargetJob && (
        <div className="fixed inset-0 bg-slate-900/60 backdrop-blur-sm z-50 flex items-center justify-center p-4">
          <div className="bg-white rounded-2xl max-w-md w-full p-6 shadow-2xl border border-slate-200 space-y-4">
            <div className="flex justify-between items-center pb-3 border-b border-slate-100">
              <h3 className="font-bold text-slate-900 text-base flex items-center gap-2">
                <Power
                  size={18}
                  className={killSwitchTargetJob.enabled ? 'text-rose-600' : 'text-emerald-600'}
                />
                {killSwitchTargetJob.enabled
                  ? 'Kill-Switch: 배치 실행 차단 확인'
                  : '배치 정상 가동(ACTIVE) 재개 확인'}
              </h3>
              <button
                onClick={() => setShowKillSwitchModal(false)}
                className="text-slate-400 hover:text-slate-600"
              >
                ✕
              </button>
            </div>

            {killSwitchTargetJob.enabled ? (
              <div className="p-3.5 bg-rose-50 border border-rose-200 rounded-xl text-xs text-rose-900 space-y-1">
                <p className="font-bold flex items-center gap-1.5 text-rose-700">
                  <AlertTriangle size={15} />
                  고위험 운영 제어 경고 ({envType} 환경)
                </p>
                <p className="text-[11px] leading-relaxed">
                  <b>'{killSwitchTargetJob.jobName}'</b> 배치를 비활성화(<code>KILLED</code>)하면 모든 워커의{' '}
                  <b>정기 Cron 스케줄이 즉시 해제</b>되고 <b>수동 실행도 차단</b>됩니다.
                </p>
              </div>
            ) : (
              <div className="p-3.5 bg-emerald-50 border border-emerald-200 rounded-xl text-xs text-emerald-900 space-y-1">
                <p className="font-bold text-emerald-800">배치 가동 재개 안내</p>
                <p className="text-[11px] leading-relaxed">
                  <b>'{killSwitchTargetJob.jobName}'</b> 배치를 <code>ACTIVE</code>로 전환하면 워커가 5초 내{' '}
                  Cron 스케줄(<code>{killSwitchTargetJob.cronExpression || '수동 전용'}</code>)을 재적용합니다.
                </p>
              </div>
            )}

            <form onSubmit={handleSubmitKillSwitch} className="space-y-4">
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">
                  {killSwitchTargetJob.enabled
                    ? '중단 사유 (금융 감사 로그 필수 기록) *'
                    : '재개 사유 (감사 로그 기록)'}
                </label>
                <textarea
                  rows={2}
                  required={killSwitchTargetJob.enabled}
                  value={killSwitchReason}
                  onChange={(e) => setKillSwitchReason(e.target.value)}
                  placeholder={
                    killSwitchTargetJob.enabled
                      ? '예: 외부 PG사 정기 점검으로 인한 정산 배치 일시 중지'
                      : '예: PG사 점검 완료에 따른 정산 배치 정상화'
                  }
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>

              {killSwitchTargetJob.enabled && (
                <div>
                  <label className="block text-xs font-bold text-slate-700 mb-1">
                    오클릭 방지 확인: 아래에 Job Key{' '}
                    <span className="font-mono text-rose-600 bg-rose-50 px-1.5 py-0.5 rounded select-all">
                      {killSwitchTargetJob.jobKey}
                    </span>
                    {' '}를 입력하세요 *
                  </label>
                  <input
                    type="text"
                    required
                    value={killSwitchConfirmKey}
                    onChange={(e) => setKillSwitchConfirmKey(e.target.value)}
                    placeholder={killSwitchTargetJob.jobKey}
                    className="w-full px-3 py-2 bg-slate-50 border border-slate-300 rounded-xl text-xs font-mono font-bold text-rose-700 focus:outline-none focus:ring-2 focus:ring-rose-500"
                  />
                </div>
              )}

              <div className="pt-3 flex justify-end gap-2 border-t border-slate-100">
                <button
                  type="button"
                  onClick={() => setShowKillSwitchModal(false)}
                  className="px-4 py-2 text-xs font-bold text-slate-600 hover:bg-slate-100 rounded-xl"
                >
                  취소
                </button>
                <button
                  type="submit"
                  disabled={
                    killSwitchTargetJob.enabled &&
                    (!killSwitchReason.trim() ||
                      killSwitchConfirmKey.trim() !== killSwitchTargetJob.jobKey)
                  }
                  className={`px-4 py-2 text-white rounded-xl text-xs font-bold flex items-center gap-1.5 shadow-lg transition-all disabled:opacity-40 disabled:cursor-not-allowed ${
                    killSwitchTargetJob.enabled
                      ? 'bg-rose-600 hover:bg-rose-700 shadow-rose-600/30'
                      : 'bg-emerald-600 hover:bg-emerald-700 shadow-emerald-600/30'
                  }`}
                >
                  <Power size={13} />
                  {killSwitchTargetJob.enabled ? 'Kill-Switch 적용 (실행 중지)' : '배치 활성화 (ACTIVE)'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
};

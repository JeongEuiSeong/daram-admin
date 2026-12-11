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
import { Button } from '../components/Button';
import { navLabel } from '../navigation';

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
  { label: '직접 실행만 (자동 실행 없음)', cron: '' },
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
          text: `'${formJobName}' (${formJobKey}) 설정과 실행 주기가 저장되었습니다. 5초 안에 새 주기가 자동 반영됩니다.`,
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
          text: `새 정기 작업 '${formJobName}' (${formJobKey})이 등록되었습니다.`,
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
        setActionMsg({ type: 'error', text: '작업을 중지하는 사유를 입력해 주세요.' });
        return;
      }
      if (killSwitchConfirmKey.trim() !== killSwitchTargetJob.jobKey) {
        setActionMsg({ type: 'error', text: '확인용 작업 키가 일치하지 않습니다.' });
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
        text: `정기 작업 '${killSwitchTargetJob.jobName}'이(가) ${
          updated.enabled ? '사용 중' : '중지됨'
        } 상태로 바뀌었습니다.`,
      });
      loadAll();
    } catch (err: any) {
      setActionMsg({ type: 'error', text: err.message });
    }
  };

  const handleDelete = async (job: BatchJob) => {
    if (!canWrite) return;
    if (!window.confirm(`정말로 정기 작업 '${job.jobName}' (${job.jobKey})을 삭제하시겠습니까?`)) return;
    setActionMsg(null);
    try {
      await deleteBatchJob(projectKey, envType, job.jobKey);
      setActionMsg({ type: 'success', text: `정기 작업 '${job.jobName}'이 삭제되었습니다.` });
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
        text: `[수동 실행 요청 완료] ${res.message} (요청 번호: ${res.commandId})`,
      });
      loadAll();
    } catch (err: any) {
      setActionMsg({ type: 'error', text: err.message });
    }
  };

  const handleStopExecution = async (executionId: string) => {
    if (!canWrite) return;
    if (!window.confirm(`실행 중인 작업(${executionId})을 중단하시겠습니까? 진행 중인 처리를 마무리한 뒤 멈춥니다.`)) return;
    setActionMsg(null);
    try {
      await stopBatchExecution(projectKey, envType, executionId);
      setActionMsg({
        type: 'success',
        text: `실행(${executionId})에 중단 요청을 보냈습니다. 진행 중인 처리를 마무리한 뒤 멈춥니다.`,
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
            완료
          </span>
        );
      case 'RUNNING':
        return (
          <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[11px] font-bold bg-indigo-50 text-indigo-700 border border-indigo-200 animate-pulse">
            <RefreshCw size={11} className="animate-spin" />
            실행 중
          </span>
        );
      case 'FAILED':
        return (
          <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[11px] font-bold bg-rose-50 text-rose-700 border border-rose-200">
            실패
          </span>
        );
      case 'STOPPED':
        return (
          <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[11px] font-bold bg-amber-50 text-amber-700 border border-amber-200">
            중단됨
          </span>
        );
      case 'SKIPPED_LOCKED':
      case 'SKIPPED_KILL_SWITCH':
        return (
          <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[11px] font-bold bg-slate-100 text-slate-600 border border-slate-200">
            {status === 'SKIPPED_LOCKED' ? '건너뜀 (다른 서버가 실행 중)' : '건너뜀 (중지된 작업)'}
          </span>
        );
      default:
        return <span className="text-xs text-slate-500">이력 없음</span>;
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
            {navLabel('batches')}
          </h2>
          <p className="text-sm text-slate-500">
            정기 작업의 실행 주기를 바꾸고, 작업을 멈추거나 다시 켜고, 직접 실행하거나 중단합니다.
          </p>
        </div>

        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={() => setAutoRefresh(!autoRefresh)}
            className={`px-3 py-1.5 rounded-lg text-[13px] font-semibold border flex items-center gap-1.5 transition-colors ${
              autoRefresh
                ? 'bg-emerald-50 border-emerald-200 text-emerald-700'
                : 'bg-white border-slate-200 text-slate-600'
            }`}
          >
            <RefreshCw size={13} className={autoRefresh ? 'animate-spin' : ''} />
            자동 새로고침 {autoRefresh ? '켜짐' : '꺼짐'}
          </button>

          {!canWrite ? (
            <span className="px-3 py-1.5 rounded-lg bg-amber-50 border border-amber-200 text-amber-800 text-xs font-semibold flex items-center gap-1.5 shadow-sm">
              <ShieldAlert size={14} className="text-amber-600" />
              조회만 가능 (변경 권한 없음)
            </span>
          ) : (
            <Button variant="primary" onClick={handleOpenCreate} icon={<Plus size={15} />}>
              새 정기 작업 등록
            </Button>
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
          <Button size="sm" onClick={() => setActionMsg(null)} icon={<X size={14} />} title="닫기" aria-label="닫기" />
        </div>
      )}

      {/* Persistent Warning Banner when any job is KILLED */}
      {disabledCount > 0 && (
        <div className="p-4 rounded-xl bg-rose-50 border border-rose-300 flex flex-col sm:flex-row sm:items-center justify-between gap-3 shadow-sm">
          <div className="flex items-start gap-2.5 text-xs text-rose-900">
            <AlertTriangle size={18} className="text-rose-600 shrink-0 mt-0.5" />
            <div>
              <p className="font-bold text-rose-800">
                주의: 현재 {disabledCount}개의 정기 작업이 중지된 상태입니다.
              </p>
              <p className="text-[11px] text-rose-700 mt-0.5">
                중지된 작업은 정해진 주기로도, 직접으로도 실행되지 않습니다. 점검이 끝나면 반드시 다시 켜 주세요.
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
          <p className="text-[11px] font-bold text-slate-500 uppercase">등록된 정기 작업</p>
          <p className="text-2xl font-black text-slate-900 mt-1">{jobs.length}</p>
        </div>
        <div className="bg-white p-4 rounded-xl border border-slate-200 shadow-sm">
          <p className="text-[11px] font-bold text-slate-500 uppercase">연결된 서버</p>
          <p className="text-2xl font-black text-emerald-600 mt-1">
            {aliveWorkers} <span className="text-xs font-semibold text-slate-500">/ {jobs.length}</span>
          </p>
        </div>
        <div className="bg-white p-4 rounded-xl border border-slate-200 shadow-sm">
          <p className="text-[11px] font-bold text-slate-500 uppercase">지금 실행 중</p>
          <p className="text-2xl font-black text-indigo-600 mt-1">{runningCount}</p>
        </div>
        <div className="bg-white p-4 rounded-xl border border-slate-200 shadow-sm">
          <p className="text-[11px] font-bold text-slate-500 uppercase">중지된 작업</p>
          <p className="text-2xl font-black text-rose-600 mt-1">{disabledCount}</p>
        </div>
      </div>

      {/* Batch Jobs Table */}
      <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
        <div className="px-6 py-4 border-b border-slate-100 flex justify-between items-center bg-slate-50/50">
          <div className="flex items-center gap-2 font-bold text-xs text-slate-700">
            <Calendar size={16} className="text-indigo-600" />
            정기 작업 목록과 실행 주기
          </div>
          <span className="text-[11px] text-slate-500">
            등록된 작업만 실행되며, 실행 주기를 바꾸면 재배포 없이 5초 안에 반영됩니다.
          </span>
        </div>

        {loading ? (
          <div className="py-12 text-center text-xs text-slate-500">정기 작업을 불러오는 중...</div>
        ) : jobs.length === 0 ? (
          <div className="p-12 text-center space-y-2">
            <Clock size={32} className="mx-auto text-slate-300" />
            <p className="text-sm font-semibold text-slate-600">등록된 정기 작업이 없습니다.</p>
            <p className="text-xs text-slate-500">
              서비스 코드의 작업 키와 맞는 정기 작업을 먼저 등록해 주세요.
            </p>
          </div>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 uppercase tracking-wider font-semibold">
                <tr>
                  <th className="px-5 py-3.5">작업 이름 / 작업 키</th>
                  <th className="px-5 py-3.5">실행 주기</th>
                  <th className="px-5 py-3.5">서버 연결 / 실행 잠금</th>
                  <th className="px-5 py-3.5">마지막 실행</th>
                  <th className="px-5 py-3.5">사용 여부</th>
                  <th className="px-5 py-3.5 text-right">관리</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 text-slate-700">
                {jobs.map((job) => (
                  <tr key={job.jobKey} className="hover:bg-slate-50 transition-colors">
                    <td className="px-5 py-4 max-w-xs">
                      <div className="flex items-center gap-2">
                        <span className="font-bold text-slate-900 text-sm">{job.jobName}</span>
                        <span className="font-mono text-[11px] bg-slate-100 text-slate-500 px-1.5 py-0.5 rounded">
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
                        <span className="text-[11px] text-slate-500 italic bg-slate-100 px-2 py-0.5 rounded">
                          직접 실행만 가능
                        </span>
                      )}
                      {job.allowConcurrent && (
                        <div className="text-[11px] text-amber-600 font-semibold mt-1">동시 실행 허용</div>
                      )}
                    </td>

                    <td className="px-5 py-4 space-y-1.5">
                      <div>
                        {job.workerAlive ? (
                          <span className="inline-flex items-center gap-1.5 text-[11px] font-bold text-emerald-700 bg-emerald-50 px-2 py-0.5 rounded-full">
                            <span className="w-1.5 h-1.5 rounded-full bg-emerald-500 animate-pulse" />
                            서버 연결됨
                          </span>
                        ) : (
                          <span className="inline-flex items-center gap-1.5 text-[11px] font-semibold text-slate-500 bg-slate-100 px-2 py-0.5 rounded-full">
                            <Server size={11} />
                            서버 연결 안 됨
                          </span>
                        )}
                      </div>
                      {job.currentLockOwner && (
                        <div className="inline-flex items-center gap-1 text-[11px] font-mono text-amber-700 bg-amber-50 border border-amber-200 px-2 py-0.5 rounded">
                          <Lock size={10} />
                          실행 잠금: {job.currentLockOwner}
                        </div>
                      )}
                    </td>

                    <td className="px-5 py-4 space-y-1">
                      {job.lastExecution ? (
                        <>
                          <div>{renderStatusBadge(job.lastExecution.status)}</div>
                          <div className="text-[11px] text-slate-500 font-mono">
                            {new Date(job.lastExecution.startedAt).toLocaleString('ko-KR')}
                          </div>
                        </>
                      ) : (
                        <span className="text-[11px] text-slate-500">실행 기록 없음</span>
                      )}
                    </td>

                    <td className="px-5 py-4">
                      {canWrite ? (
                        <button
                          type="button"
                          onClick={() => handleOpenKillSwitchModal(job)}
                          title={job.enabled ? '작업 일시 중지 (확인 단계가 있습니다)' : '작업 다시 켜기'}
                          className={`px-2.5 py-1 rounded-full text-[13px] font-bold inline-flex items-center gap-1 border transition-all ${
                            job.enabled
                              ? 'bg-emerald-50 text-emerald-700 border-emerald-200 hover:bg-emerald-100'
                              : 'bg-rose-50 text-rose-700 border-rose-200 hover:bg-rose-100'
                          }`}
                        >
                          <Power size={12} />
                          {job.enabled ? '사용 중' : '중지됨'}
                        </button>
                      ) : (
                        <span
                          className={`px-2.5 py-1 rounded-full text-[11px] font-bold inline-flex items-center gap-1 ${
                            job.enabled ? 'bg-emerald-50 text-emerald-700' : 'bg-rose-50 text-rose-700'
                          }`}
                        >
                          {job.enabled ? '사용 중' : '중지됨'}
                        </span>
                      )}
                    </td>

                    <td className="px-5 py-4 text-right">
                      <div className="flex items-center justify-end gap-1.5">
                        <Button
                          size="sm"
                          variant={selectedJobFilter === job.jobKey ? 'primary' : 'secondary'}
                          onClick={() => setSelectedJobFilter(selectedJobFilter === job.jobKey ? '' : job.jobKey)}
                          title="이 작업의 실행 기록만 보기"
                        >
                          실행 기록
                        </Button>
                        {canWrite && (
                          <>
                            <Button
                              size="sm"
                              variant="primary"
                              onClick={() => handleOpenTrigger(job)}
                              disabled={!job.enabled}
                              icon={<Play size={11} />}
                              title="값을 지정해 지금 바로 실행"
                            >
                              직접 실행
                            </Button>
                            <Button
                              size="sm"
                              onClick={() => handleOpenEdit(job)}
                              icon={<Edit2 size={13} />}
                              title="이름, 설명, 실행 주기 수정"
                              aria-label="정기 작업 수정"
                            />
                            <Button
                              size="sm"
                              variant="danger"
                              onClick={() => handleDelete(job)}
                              icon={<Trash2 size={13} />}
                              title="정기 작업 삭제"
                              aria-label="정기 작업 삭제"
                            />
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
            정기 작업 실행 기록
            {selectedJobFilter && (
              <span className="ml-2 px-2 py-0.5 bg-indigo-100 text-indigo-700 rounded-full font-mono text-[11px] flex items-center gap-1">
                필터: {selectedJobFilter}
                <button
                  type="button"
                  onClick={() => setSelectedJobFilter('')}
                  className="hover:text-indigo-900"
                  title="필터 해제"
                  aria-label="필터 해제"
                >
                  ✕
                </button>
              </span>
            )}
          </div>
          <span className="text-[11px] text-slate-500">최근 30건 표시</span>
        </div>

        {executions.length === 0 ? (
          <div className="py-10 text-center text-xs text-slate-500">실행 기록이 아직 없습니다.</div>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 uppercase tracking-wider font-semibold">
                <tr>
                  <th className="px-5 py-3">상태</th>
                  <th className="px-5 py-3">작업 키 / 실행 번호</th>
                  <th className="px-5 py-3">실행 방식 / 실행자</th>
                  <th className="px-5 py-3">실행한 서버</th>
                  <th className="px-5 py-3">처리 건수 (성공/실패) · 지표</th>
                  <th className="px-5 py-3">시작 / 종료 시각</th>
                  {canWrite && <th className="px-5 py-3 text-right">관리</th>}
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 text-slate-700">
                {executions.map((exec) => (
                  <tr key={exec.executionId} className="hover:bg-slate-50">
                    <td className="px-5 py-3.5">{renderStatusBadge(exec.status)}</td>
                    <td className="px-5 py-3.5">
                      <div className="font-mono font-bold text-slate-900">{exec.jobKey}</div>
                      <div className="font-mono text-[11px] text-slate-500">{exec.executionId}</div>
                      {exec.errorMessage && (
                        <div className="mt-1 text-[11px] text-rose-600 bg-rose-50 px-2 py-1 rounded border border-rose-100 max-w-md break-all">
                          {exec.errorMessage}
                        </div>
                      )}
                    </td>
                    <td className="px-5 py-3.5">
                      <span
                        className={`text-[11px] font-bold px-1.5 py-0.5 rounded ${
                          exec.triggerType === 'MANUAL'
                            ? 'bg-amber-50 text-amber-700 border border-amber-200'
                            : 'bg-slate-100 text-slate-600'
                        }`}
                      >
                        {exec.triggerType === 'MANUAL' ? '직접 실행' : exec.triggerType === 'SCHEDULED' ? '자동 실행' : exec.triggerType}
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
                              className="text-[11px] px-1.5 py-0.5 rounded bg-indigo-50 text-indigo-700 border border-indigo-100"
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
                          <Button
                            size="sm"
                            variant="danger"
                            onClick={() => handleStopExecution(exec.executionId)}
                            icon={<Square size={10} />}
                          >
                            실행 중단
                          </Button>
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
                {isEditing ? `정기 작업 수정 (${formJobKey})` : '새 정기 작업 등록'}
              </h3>
              <Button size="sm" onClick={() => setShowJobModal(false)} icon={<X size={14} />} title="닫기" aria-label="닫기" />
            </div>

            <form onSubmit={handleSubmitJob} className="space-y-4">
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">
                  작업 키 (서비스 코드의 작업 식별자) *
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
                <label className="block text-xs font-bold text-slate-700 mb-1">작업 이름 *</label>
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
                <label className="block text-xs font-bold text-slate-700 mb-1">설명</label>
                <textarea
                  rows={2}
                  value={formDesc}
                  onChange={(e) => setFormDesc(e.target.value)}
                  placeholder="작업의 목적과 처리 내용을 입력하세요."
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>

              <div className="p-3.5 bg-slate-50 rounded-xl border border-slate-200 space-y-2.5">
                <label className="block text-xs font-bold text-slate-800">
                  실행 주기 (6칸: 초 분 시 일 월 요일)
                </label>
                <input
                  type="text"
                  value={formCron}
                  onChange={(e) => setFormCron(e.target.value)}
                  placeholder="예: 0 0 2 * * * (비워두면 직접 실행만 가능)"
                  className="w-full px-3 py-2 bg-white border border-slate-300 rounded-lg text-xs font-mono font-bold text-indigo-700 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />

                {/* Presets */}
                <div className="flex flex-wrap gap-1.5">
                  {CRON_PRESETS.map((p) => (
                    <button
                      type="button"
                      key={p.label}
                      onClick={() => setFormCron(p.cron)}
                      className="px-2 py-1 bg-white hover:bg-indigo-50 border border-slate-200 hover:border-indigo-300 rounded text-[13px] font-medium text-slate-700 transition-colors"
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
                      <div className="mt-1 space-y-0.5 font-mono text-[11px]">
                        <p className="text-emerald-700 font-semibold">다음 실행 예정 시각:</p>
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
                  기본 실행 값 (JSON)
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
                <span>같은 작업의 동시 실행 허용 (기본: 꺼짐 - 이미 실행 중이면 중복 실행하지 않음)</span>
              </label>

              <div className="pt-3 flex justify-end gap-2 border-t border-slate-100">
                <Button onClick={() => setShowJobModal(false)}>취소</Button>
                <Button type="submit" variant="primary" disabled={cronPreview !== null && !cronPreview.valid}>
                  {isEditing ? '변경사항 저장' : '정기 작업 등록'}
                </Button>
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
                정기 작업 직접 실행
              </h3>
              <Button size="sm" onClick={() => setShowTriggerModal(false)} icon={<X size={14} />} title="닫기" aria-label="닫기" />
            </div>

            <div className="p-3 bg-indigo-50/70 rounded-xl border border-indigo-100 text-xs">
              <p className="font-bold text-indigo-900">{triggerTargetJob.jobName}</p>
              <p className="font-mono text-[11px] text-indigo-600">{triggerTargetJob.jobKey}</p>
            </div>

            <form onSubmit={handleSubmitTrigger} className="space-y-4">
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">
                  실행 값 (JSON)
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
                  실행 사유 (작업 기록에 남습니다)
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
                <Button onClick={() => setShowTriggerModal(false)}>취소</Button>
                <Button type="submit" variant="primary" icon={<Play size={13} />}>
                  지금 실행
                </Button>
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
                  ? '정기 작업 중지 확인'
                  : '정기 작업 다시 켜기 확인'}
              </h3>
              <Button size="sm" onClick={() => setShowKillSwitchModal(false)} icon={<X size={14} />} title="닫기" aria-label="닫기" />
            </div>

            {killSwitchTargetJob.enabled ? (
              <div className="p-3.5 bg-rose-50 border border-rose-200 rounded-xl text-xs text-rose-900 space-y-1">
                <p className="font-bold flex items-center gap-1.5 text-rose-700">
                  <AlertTriangle size={15} />
                  주의: 운영 중인 작업을 멈추는 변경입니다 ({envType} 환경)
                </p>
                <p className="text-[11px] leading-relaxed">
                  <b>'{killSwitchTargetJob.jobName}'</b> 작업을 중지하면{' '}
                  <b>정해진 주기의 자동 실행이 즉시 멈추고</b>, <b>직접 실행도 막힙니다</b>.
                </p>
              </div>
            ) : (
              <div className="p-3.5 bg-emerald-50 border border-emerald-200 rounded-xl text-xs text-emerald-900 space-y-1">
                <p className="font-bold text-emerald-800">작업 다시 켜기 안내</p>
                <p className="text-[11px] leading-relaxed">
                  <b>'{killSwitchTargetJob.jobName}'</b> 작업을 다시 켜면 5초 안에{' '}
                  실행 주기(<code>{killSwitchTargetJob.cronExpression || '직접 실행만 가능'}</code>)가 다시 적용됩니다.
                </p>
              </div>
            )}

            <form onSubmit={handleSubmitKillSwitch} className="space-y-4">
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">
                  {killSwitchTargetJob.enabled
                    ? '중지 사유 (작업 기록에 남습니다) *'
                    : '다시 켜는 사유 (작업 기록에 남습니다)'}
                </label>
                <textarea
                  rows={2}
                  required={killSwitchTargetJob.enabled}
                  value={killSwitchReason}
                  onChange={(e) => setKillSwitchReason(e.target.value)}
                  placeholder={
                    killSwitchTargetJob.enabled
                      ? '예: 외부 PG사 정기 점검으로 정산 작업 일시 중지'
                      : '예: PG사 점검이 끝나 정산 작업 재개'
                  }
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>

              {killSwitchTargetJob.enabled && (
                <div>
                  <label className="block text-xs font-bold text-slate-700 mb-1">
                    실수 방지: 아래에 작업 키{' '}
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
                <Button onClick={() => setShowKillSwitchModal(false)}>취소</Button>
                <Button
                  type="submit"
                  variant={killSwitchTargetJob.enabled ? 'danger' : 'primary'}
                  disabled={
                    killSwitchTargetJob.enabled &&
                    (!killSwitchReason.trim() ||
                      killSwitchConfirmKey.trim() !== killSwitchTargetJob.jobKey)
                  }
                  icon={<Power size={13} />}
                >
                  {killSwitchTargetJob.enabled ? '작업 중지' : '작업 다시 켜기'}
                </Button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
};

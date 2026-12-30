import {PageHeader,ResourcePanel} from './ResourcePanel';
export default function Platform(){return <><PageHeader title="平台管理" legacy="platform"/><ResourcePanel title="租户用量" url="/platform/usage"/><ResourcePanel title="Worker 状态" url="/platform/workers"/><ResourcePanel title="推送设备" url="/platform/push/devices"/></>;}

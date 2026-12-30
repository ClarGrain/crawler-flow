import {PageHeader,ResourcePanel} from '../../platform/view/ResourcePanel';
export default function View(){return <><PageHeader title="AI 助手" legacy="ai"/><ResourcePanel title="模型配置（不发起模型调用）" url="/ai/config" fields={["provider","model","baseUrl","enabled","mode","configured","hasApiKey"]}/></>;}

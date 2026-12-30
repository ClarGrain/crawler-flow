import {PageHeader,ResourcePanel} from '../../platform/view/ResourcePanel';
export default function View(){return <><PageHeader title="选择器健康" legacy="selector-health"/><ResourcePanel title="健康概览" url="/selector-health/summary"/><ResourcePanel title="流程状态" url="/selector-health/flows"/></>;}
